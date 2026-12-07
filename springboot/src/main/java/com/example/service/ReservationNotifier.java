package com.example.service;

import cn.hutool.core.lang.Dict;
import com.example.common.WebSocketServer;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import org.springframework.stereotype.Component;

/** 预约状态变化后的通知。抽成接口是为了能验证"事务回滚时不发通知"——静态方法没法打桩。 */
public interface ReservationNotifier {

    void settled(Reservation reservation, ReservationStatus target, String reason);

    @Component
    class WebSocketReservationNotifier implements ReservationNotifier {

        @Override
        public void settled(Reservation reservation, ReservationStatus target, String reason) {
            WebSocketServer.sendToUser(reservation.getUserId(), "reservationSettled",
                    Dict.create()
                            .set("reservationId", reservation.getId())
                            .set("status", target.getCode())
                            .set("message", reason));
        }
    }
}
