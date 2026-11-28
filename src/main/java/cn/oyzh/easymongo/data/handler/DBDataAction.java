package cn.oyzh.easymongo.data.handler;

/**
 * 数据库数据处理动作。
 *
 * @since 2026-11-28
 */
public interface DBDataAction {

    /**
     * 执行数据处理动作。
     *
     * @throws Exception 异常
     */
    void doAction() throws Exception;
}
