package cn.oyzh.easymongo.data.handler;


import cn.oyzh.fx.plus.util.FXUtil;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 数据库数据处理基类，提供中断控制、消息与进度回调等通用能力
 *
 * @author oyzh
 * @since 2024/08/29
 */
public abstract class DBDataHandler implements DBDataAction {

    /**
     * 动态计算调度器
     */
    private static final ScheduledExecutorService ASYNC_CALCULATOR =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "mongo-data-action-calc");
                thread.setDaemon(true);
                return thread;
            });

    /**
     * 中断标志位
     */
    protected AtomicBoolean interrupt;

    /**
     * 消息处理
     */
    private Consumer<String> messageHandler;

    /**
     * 进度处理
     */
    private Consumer<Integer> processedHandler;

    /**
     * 待提交成功数量
     */
    private final AtomicInteger pendingSuccess = new AtomicInteger();

    /**
     * 待提交失败数量
     */
    private final AtomicInteger pendingFail = new AtomicInteger();

    /**
     * 是否请求刷新状态
     */
    private final AtomicBoolean statusUpdateRequested = new AtomicBoolean();

    /**
     * 进度刷新是否已提交
     */
    private final AtomicBoolean processedUpdateScheduled = new AtomicBoolean();

    /**
     * 动态计算任务
     */
    private ScheduledFuture<?> asyncCalcFuture;

    /**
     * 设置中断
     *
     * @param interrupt 中断标志位
     */
    public void interrupt(boolean interrupt) {
        if (this.interrupt == null) {
            this.interrupt = new AtomicBoolean(interrupt);
        } else {
            this.interrupt.set(interrupt);
        }
        if (interrupt) {
            this.asyncCalcFinish();
        }
    }

    /**
     * 中断
     */
    public void interrupt() {
        this.interrupt(true);
    }

    /**
     * 检查中断，如果中断则抛出中断异常
     *
     * @throws InterruptedException 中断异常
     */
    protected void checkInterrupt() throws InterruptedException {
        if (this.interrupt != null && this.interrupt.get()) {
            throw new InterruptedException();
        }
    }

    /**
     * 发送异常
     *
     * @param ex 异常
     */
    protected void exception(Exception ex) throws Exception {
        if (ex instanceof InterruptedException) {
            throw ex;
        }
        if (this.messageHandler != null) {
            this.messageHandler.accept(ex.getMessage());
        } else {
            ex.printStackTrace();
        }
    }

    /**
     * 发送消息
     *
     * @param message 消息
     */
    protected void message(String message) {
        if (this.messageHandler != null) {
            this.messageHandler.accept(message);
        }
    }

    /**
     * 更新进度
     *
     * @param processed 进度
     */
    protected void processed(int processed) {
        if (processed > 0) {
            this.pendingSuccess.addAndGet(processed);
        } else if (processed < 0) {
            this.pendingFail.addAndGet(Math.abs(processed));
        } else {
            this.statusUpdateRequested.set(true);
        }
        if (this.processedHandler != null
                && this.processedUpdateScheduled.compareAndSet(false, true)) {
            FXUtil.runLater(this::flushProcessed);
        }
    }

    @Override
    public final void doAction() throws Exception {
        this.asyncCalcStart();
        try {
            this.doActionInternal();
        } finally {
            this.asyncCalcFinish();
        }
    }

    /**
     * 执行具体动作。
     *
     * @throws Exception 异常
     */
    protected abstract void doActionInternal() throws Exception;

    /**
     * 开始异步计算动态状态。
     */
    public synchronized void asyncCalcStart() {
        this.asyncCalcFinish();
        this.asyncCalcFuture = ASYNC_CALCULATOR.scheduleAtFixedRate(
                () -> this.processed(0), 1, 1, TimeUnit.SECONDS);
    }

    /**
     * 结束异步计算动态状态。
     */
    public synchronized void asyncCalcFinish() {
        if (this.asyncCalcFuture != null) {
            this.asyncCalcFuture.cancel(false);
            this.asyncCalcFuture = null;
        }
    }

    private void flushProcessed() {
        try {
            Consumer<Integer> handler = this.processedHandler;
            if (handler == null) {
                this.pendingSuccess.set(0);
                this.pendingFail.set(0);
                this.statusUpdateRequested.set(false);
                return;
            }
            int success = this.pendingSuccess.getAndSet(0);
            int fail = this.pendingFail.getAndSet(0);
            boolean status = this.statusUpdateRequested.getAndSet(false);
            if (success > 0) {
                handler.accept(success);
            }
            if (fail > 0) {
                handler.accept(-fail);
            }
            if (status && success == 0 && fail == 0) {
                handler.accept(0);
            }
        } finally {
            this.processedUpdateScheduled.set(false);
            if (this.pendingSuccess.get() > 0
                    || this.pendingFail.get() > 0
                    || this.statusUpdateRequested.get()) {
                if (this.processedUpdateScheduled.compareAndSet(false, true)) {
                    FXUtil.runLater(this::flushProcessed);
                }
            }
        }
    }

    /**
     * 递增进度
     */
    protected void processedIncr() {
        this.processedIncr(1);
    }

    /**
     * 递增进度
     */
    protected void processedIncr(int incr) {
        if (incr < 0) {
            incr = Math.abs(incr);
        }
        this.processed(incr);
    }

    /**
     * 递减进度
     */
    protected void processedDecr() {
        this.processedDecr(-1);
    }

    /**
     * 递减进度
     */
    protected void processedDecr(int decr) {
        if (decr > 0) {
            this.processed(-decr);
        } else {
            this.processed(decr);
        }
    }

    /**
     * 获取中断标志位
     *
     * @return 中断标志位
     */
    public AtomicBoolean getInterrupt() {
        return interrupt;
    }

    /**
     * 设置中断标志位
     *
     * @param interrupt 中断标志位
     */
    public void setInterrupt(AtomicBoolean interrupt) {
        this.interrupt = interrupt;
    }

    /**
     * 获取消息处理器
     *
     * @return 消息处理器
     */
    public Consumer<String> getMessageHandler() {
        return messageHandler;
    }

    /**
     * 设置消息处理器
     *
     * @param messageHandler 消息处理器
     * @return 当前处理器
     */
    public DBDataHandler setMessageHandler(Consumer<String> messageHandler) {
        this.messageHandler = messageHandler;
        return this;
    }

    /**
     * 获取进度处理器
     *
     * @return 进度处理器
     */
    public Consumer<Integer> getProcessedHandler() {
        return processedHandler;
    }

    /**
     * 设置进度处理器
     *
     * @param processedHandler 进度处理器
     */
    public void setProcessedHandler(Consumer<Integer> processedHandler) {
        this.processedHandler = processedHandler;
    }
}
