package com.example.common.ws;

import com.example.common.AuthPrincipal;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 房间登记组件：在线状态的事实来源。不需要容器、不需要数据库。
 */
class RoomRegistryTest {

    /** 测试用的发送通道：记录收到的消息，可设为抛异常、阻塞或已关闭 */
    private static final class FakeChannel implements SessionChannel {
        private final String id;
        private final List<String> sent = new CopyOnWriteArrayList<>();
        private volatile boolean open = true;
        private volatile RuntimeException failWith;
        private volatile CountDownLatch block;
        private volatile CountDownLatch entered;
        private volatile String closeReason;

        FakeChannel(String id) {
            this.id = id;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void send(String text) {
            if (entered != null) {
                entered.countDown();
            }
            if (block != null) {
                try {
                    block.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failWith != null) {
                throw failWith;
            }
            sent.add(text);
        }

        @Override
        public void close(String reason) {
            open = false;
            closeReason = reason;
        }
    }

    private static RoomRegistry.SessionInfo user(int id) {
        return new RoomRegistry.SessionInfo(AuthPrincipal.of("user", id), "用户" + id, "/files/a.png");
    }

    private static RoomRegistry.SessionInfo admin(int id) {
        return new RoomRegistry.SessionInfo(AuthPrincipal.of("admin", id), "[管理员]" + id, "/files/b.png");
    }

    // ---------- 守恒 ----------

    @Test
    void joinAndLeave_conservesCount() {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        FakeChannel a = new FakeChannel("a");
        FakeChannel b = new FakeChannel("b");

        assertTrue(registry.join(1, a, user(1), 10).accepted());
        assertTrue(registry.join(1, b, user(2), 10).accepted());
        assertEquals(2, registry.size(1));
        assertEquals(2, registry.totalOnline());

        assertTrue(registry.leave(1, "a"));
        assertTrue(registry.leave(1, "b"));
        assertEquals(0, registry.size(1));
        assertEquals(0, registry.totalOnline());
        assertTrue(registry.roomIds().isEmpty(), "房间空了就不占内存");
    }

    @Test
    void rejectedConnectionsNeverChangeTheCount() {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        FakeChannel member = new FakeChannel("a");
        registry.join(1, member, user(1), 1);

        // 房间已满：被拒
        RoomRegistry.JoinResult full = registry.join(1, new FakeChannel("b"), user(2), 1);
        assertFalse(full.accepted());
        assertEquals("房间已满", full.reason());
        // 同一用户重复加入（房间没满）：被拒
        RoomRegistry.JoinResult duplicate = registry.join(1, new FakeChannel("c"), user(1), 10);
        assertFalse(duplicate.accepted());
        assertEquals("你已经在此聊天室中", duplicate.reason());

        assertEquals(1, registry.size(1), "被拒的连接不改变人数");
        // 被拒的连接断开时调用 leave：什么也不发生
        assertFalse(registry.leave(1, "b"));
        assertFalse(registry.leave(1, "c"));
        assertFalse(registry.leave(99, "a"), "不存在的房间");
        assertEquals(1, registry.size(1));
    }

    @Test
    void adminAndUserWithTheSameIdAreDifferentIdentities() {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        assertTrue(registry.join(1, new FakeChannel("a"), user(3), 10).accepted());
        assertTrue(registry.join(1, new FakeChannel("b"), admin(3), 10).accepted());
        assertEquals(2, registry.size(1), "编号相同但身份类型不同，不算重复加入");
    }

    @Test
    void lastSeat_twoThreads_onlyOneWins() throws Exception {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 200; round++) {
                FakeChannel a = new FakeChannel("a-" + round);
                FakeChannel b = new FakeChannel("b-" + round);
                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                var first = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return registry.join(1, a, user(1), 1).accepted();
                });
                var second = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return registry.join(1, b, user(2), 1).accepted();
                });
                ready.await();
                go.countDown();
                boolean firstWon = first.get(5, TimeUnit.SECONDS);
                boolean secondWon = second.get(5, TimeUnit.SECONDS);
                assertNotEquals(firstWon, secondWon, "第 " + round + " 轮：恰好一个成功");
                assertEquals(1, registry.size(1));
                registry.leave(1, a.id());
                registry.leave(1, b.id());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------- 广播 ----------

    @Test
    void broadcast_reachesEveryMember() {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        FakeChannel a = new FakeChannel("a");
        FakeChannel b = new FakeChannel("b");
        registry.join(1, a, user(1), 10);
        registry.join(1, b, user(2), 10);

        registry.broadcast(1, "hello");

        assertEquals(List.of("hello"), a.sent);
        assertEquals(List.of("hello"), b.sent);
    }

    @Test
    void oneChannelFails_othersStillReceive() {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        FakeChannel broken = new FakeChannel("broken");
        broken.failWith = new IllegalStateException("concurrent write");
        FakeChannel healthy = new FakeChannel("healthy");
        registry.join(1, broken, user(1), 10);
        registry.join(1, healthy, user(2), 10);

        registry.broadcast(1, "hello");

        assertEquals(List.of("hello"), healthy.sent, "坏掉的那个连接不影响其余连接");
        assertFalse(broken.open, "发送失败的连接被关闭");
    }

    @Test
    void concurrentBroadcasts_everyMemberGetsEveryMessage() throws Exception {
        RoomRegistry registry = new RoomRegistry(Executors.newFixedThreadPool(4));
        FakeChannel[] channels = {new FakeChannel("a"), new FakeChannel("b"), new FakeChannel("c")};
        for (int i = 0; i < channels.length; i++) {
            registry.join(1, channels[i], user(i + 1), 10);
        }
        int rounds = 100;
        ExecutorService broadcasters = Executors.newFixedThreadPool(2);
        try {
            broadcasters.submit(() -> {
                for (int i = 0; i < rounds; i++) {
                    registry.broadcast(1, "A" + i);
                }
            });
            broadcasters.submit(() -> {
                for (int i = 0; i < rounds; i++) {
                    registry.broadcast(1, "B" + i);
                }
            });
            broadcasters.shutdown();
            assertTrue(broadcasters.awaitTermination(10, TimeUnit.SECONDS));

            for (FakeChannel channel : channels) {
                awaitSize(channel, 2 * rounds);
                assertEquals(2 * rounds, channel.sent.size(), "会话 " + channel.id + " 收到全部消息");
                // 同一个发送方的消息保持先后顺序
                assertEquals("A0", channel.sent.stream().filter(s -> s.startsWith("A")).findFirst().orElse(null));
                assertEquals("B0", channel.sent.stream().filter(s -> s.startsWith("B")).findFirst().orElse(null));
            }
        } finally {
            broadcasters.shutdownNow();
        }
    }

    @Test
    void stuckChannel_doesNotDelayOthers() throws Exception {
        RoomRegistry registry = new RoomRegistry(Executors.newFixedThreadPool(4));
        FakeChannel stuck = new FakeChannel("stuck");
        stuck.block = new CountDownLatch(1);
        stuck.entered = new CountDownLatch(1);
        FakeChannel healthy = new FakeChannel("healthy");
        registry.join(1, stuck, user(1), 10);
        registry.join(1, healthy, user(2), 10);

        long start = System.nanoTime();
        registry.broadcast(1, "hello");
        assertTrue(stuck.entered.await(2, TimeUnit.SECONDS), "卡住的连接确实进入了发送");
        awaitSize(healthy, 1);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs < 1000, "其余会话应在 1 秒内收到，实际 " + elapsedMs + " ms");
        assertEquals(0, stuck.sent.size());

        stuck.block.countDown();
        awaitSize(stuck, 1);
    }

    // ---------- 单播与限频 ----------

    @Test
    void sendTo_onlyReachesTheTarget() {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        FakeChannel a = new FakeChannel("a");
        FakeChannel b = new FakeChannel("b");
        registry.join(1, a, user(1), 10);
        registry.join(1, b, user(2), 10);

        registry.sendTo(1, "a", "only-for-a");

        assertEquals(List.of("only-for-a"), a.sent);
        assertTrue(b.sent.isEmpty());
    }

    @Test
    void sendToIdentity_matchesTypeAndId() {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        FakeChannel reader = new FakeChannel("reader");
        FakeChannel manager = new FakeChannel("manager");
        registry.join(1, reader, user(3), 10);
        registry.join(2, manager, admin(3), 10);

        registry.sendToIdentity(AuthPrincipal.Type.USER, 3, "for-reader");
        registry.sendToType(AuthPrincipal.Type.ADMIN, "for-admins");

        assertEquals(List.of("for-reader"), reader.sent, "编号相同的管理员不会收到发给读者的通知");
        assertEquals(List.of("for-admins"), manager.sent);
    }

    @Test
    void rateLimit_allowsBurstOfTwoThenRejects() throws InterruptedException {
        RoomRegistry registry = new RoomRegistry(Runnable::run);
        registry.join(1, new FakeChannel("a"), user(1), 10);
        RoomRegistry.Member member = registry.member(1, "a").orElseThrow();

        assertTrue(member.tryAcquire());
        assertTrue(member.tryAcquire());
        assertFalse(member.tryAcquire(), "桶里只有 2 个令牌：紧接着的第三条被拒");
        assertFalse(member.tryAcquire());

        Thread.sleep(1000); // 一秒补 2 个
        assertTrue(member.tryAcquire(), "正常节奏（每秒一条）不会被拒");
        assertTrue(member.tryAcquire());
    }

    private static void awaitSize(FakeChannel channel, int expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (channel.sent.size() < expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        AtomicInteger size = new AtomicInteger(channel.sent.size());
        assertEquals(expected, size.get(), "会话 " + channel.id + " 收到的消息数");
    }
}
