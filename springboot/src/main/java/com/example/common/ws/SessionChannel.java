package com.example.common.ws;

/**
 * 会话发送通道。登记组件只认识这个接口，不认识容器的 Session——
 * 守恒、容量、重复加入这些规则因此不需要真实连接就能测试。
 */
public interface SessionChannel {

    /** 会话标识（容器分配） */
    String id();

    boolean isOpen();

    /**
     * 发送一条文本。同一通道上的并发发送被串行化；
     * 发送失败或超时会关闭通道并抛出运行时异常，由调用方决定是否继续。
     */
    void send(String text);

    /** 关闭连接 */
    void close(String reason);
}
