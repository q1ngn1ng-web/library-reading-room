package com.example.service;

import com.example.dao.ChatRoomDao;
import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.service.NoticeService;
import com.example.entity.Seat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 助手意图路由与降级单测（不联网：LLM 输出用可覆盖的解析入口模拟） */
@ExtendWith(MockitoExtension.class)
class AssistantServiceTest {

    @Mock
    private SeatDao seatDao;

    @Mock
    private NoticeService noticeService;

    @Mock
    private ChatRoomDao chatRoomDao;

    @Mock
    private ReservationDao reservationDao;

    @Mock
    private ReservationService reservationService;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOps;

    private AssistantService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new AssistantService();
        set("seatDao", seatDao);
        set("noticeService", noticeService);
        set("stringRedisTemplate", stringRedisTemplate);
        set("chatRoomDao", chatRoomDao);
        set("reservationDao", reservationDao);
        set("reservationService", reservationService);
        set("apiKey", "test-key");
        set("baseUrl", "http://localhost:9");
        set("model", "test-model");
    }

    private void set(String field, Object value) throws Exception {
        Field f = AssistantService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(service, value);
    }

    private Seat seat(int number, int status) {
        Seat s = new Seat();
        s.setNumber(number);
        s.setStatus(status);
        return s;
    }

    @Test
    void disabled_when_key_blank() throws Exception {
        set("apiKey", "");
        assertNull(service.answer(1, "3楼有空座吗"), "未配置 key 时 answer 返回 null（调用方跳过）");
        assertFalse(service.isEnabled());
    }

    @Test
    void quota_denied_when_redis_throws() {
        when(stringRedisTemplate.opsForValue()).thenThrow(new RuntimeException("redis down"));
        assertFalse(service.tryAcquireQuota(1), "Redis 异常按限频命中处理（从严）");
    }

    @Test
    void query_seats_routes_and_filters_free() throws Exception {
        when(seatDao.findByRoomId(3)).thenReturn(Arrays.asList(seat(7, 0), seat(8, 2), seat(9, 0)));
        // 直连 route：模拟 LLM 已解析出的意图 JSON
        String reply = service.answerViaIntent(1, "{\"intent\":\"QUERY_SEATS\",\"floor\":3}");
        assertTrue(reply.contains("2 个"), reply);
        assertTrue(reply.contains("7、9"), reply);
        verify(seatDao).findByRoomId(3);
    }

    @Test
    void query_seats_none_found_friendly() throws Exception {
        when(seatDao.findByRoomId(3)).thenReturn(Collections.singletonList(seat(1, 2)));
        String reply = service.answerViaIntent(1, "{\"intent\":\"QUERY_SEATS\",\"floor\":3}");
        assertTrue(reply.contains("没有符合条件的空座"), reply);
    }

    @Test
    void query_quiet_routes_to_rule_query() throws Exception {
        when(seatDao.findQuietSeats(eq(5), anyInt())).thenReturn(Collections.singletonList(seat(12, 0)));
        String reply = service.answerViaIntent(1, "{\"intent\":\"QUERY_QUIET\",\"floor\":5}");
        assertTrue(reply.contains("12"), reply);
        verify(seatDao).findQuietSeats(eq(5), anyInt());
    }

    @Test
    void reserve_without_number_returns_candidates() throws Exception {
        when(seatDao.findQuietSeats(eq(1), anyInt())).thenReturn(Arrays.asList(seat(3, 0), seat(4, 0)));
        String reply = service.answerViaIntent(1,
                "{\"intent\":\"RESERVE\",\"floor\":1,\"number\":null}");
        assertTrue(reply.contains("帮我约 1 楼 X 号"), reply);
        verify(reservationService, never()).reserve(any());
    }

    @Test
    void recommend_quiet_returns_first_candidate_with_reason() throws Exception {
        when(seatDao.findQuietSeats(eq(1), anyInt())).thenReturn(Arrays.asList(seat(7, 0), seat(8, 0)));
        when(reservationDao.findHistoryByUserId(1)).thenReturn(Collections.emptyList());
        String reply = service.answerViaIntent(1,
                "{\"intent\":\"RECOMMEND\",\"floor\":1,\"quiet\":true}");
        assertTrue(reply.contains("旁边和对面都没有人"), reply);
        assertTrue(reply.contains("7"), reply);
    }

    @Test
    void recommend_prefers_most_frequent_seat_if_free() throws Exception {
        Seat a = seat(5, 0); a.setId(5);
        Seat b = seat(9, 0); b.setId(9);
        when(seatDao.findByRoomId(1)).thenReturn(Arrays.asList(a, b));
        // 历史：6 号座（seatId 假设 5 对应的已完成预约 2 次）——用 seatId=5 匹配候选池第一个
        com.example.entity.Reservation done1 = new com.example.entity.Reservation();
        done1.setSeatId(5); done1.setStatus(6);
        com.example.entity.Reservation done2 = new com.example.entity.Reservation();
        done2.setSeatId(5); done2.setStatus(6);
        when(reservationDao.findHistoryByUserId(1)).thenReturn(Arrays.asList(done1, done2));
        String reply = service.answerViaIntent(1,
                "{\"intent\":\"RECOMMEND\",\"floor\":1,\"quiet\":false}");
        assertTrue(reply.contains("最常坐"), reply);
        assertTrue(reply.contains("近2 次"), reply);
    }

    @Test
    void recommend_empty_pool_honest() throws Exception {
        when(seatDao.findQuietSeats(eq(3), anyInt())).thenReturn(Collections.emptyList());
        String reply = service.answerViaIntent(1,
                "{\"intent\":\"RECOMMEND\",\"floor\":3,\"quiet\":true}");
        assertTrue(reply.contains("暂时没有"), reply);
    }

    @Test
    void reserve_success_replies_with_seat_and_signin_reminder() {
        when(seatDao.findByRoomIdAndNumber(1, 3)).thenReturn(seat(3, 0));
        when(reservationDao.findCurrentByUserId(1)).thenReturn(null);
        com.example.common.Result ok = com.example.common.Result.success();
        ok.setCode("0");
        when(reservationService.reserve(any())).thenReturn(ok);
        String reply = service.answerViaIntent(1,
                "{\"intent\":\"RESERVE\",\"floor\":1,\"number\":3}");
        assertTrue(reply.contains("已为你预约 1 楼 3 号"), reply);
        assertTrue(reply.contains("30 分钟"), reply);
    }

    @Test
    void reserve_rejected_when_active_reservation_exists() {
        com.example.entity.Reservation cur = new com.example.entity.Reservation();
        cur.setStatus(1);
        when(reservationDao.findCurrentByUserId(1)).thenReturn(cur);
        String reply = service.answerViaIntent(1,
                "{\"intent\":\"RESERVE\",\"floor\":1,\"number\":3}");
        assertTrue(reply.contains("同时只能持有一个活跃预约"), reply);
        verify(reservationService, never()).reserve(any());
    }

    @Test
    void unknown_intent_gives_guidance() throws Exception {
        String reply = service.answerViaIntent(1, "{\"intent\":\"UNKNOWN\"}");
        assertTrue(reply.contains("我可以帮你查座位"), reply);
    }

    @Test
    void missing_floor_asks_back() throws Exception {
        String reply = service.answerViaIntent(1, "{\"intent\":\"QUERY_SEATS\",\"floor\":null}");
        assertTrue(reply.contains("请告诉我楼层"), reply);
    }
}
