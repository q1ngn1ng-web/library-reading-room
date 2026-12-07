package com.example.service.impl;

import com.example.dao.ReservationDao;
import com.example.dao.SeatDao;
import com.example.entity.Reservation;
import com.example.entity.ReservationStatus;
import com.example.entity.Seat;
import com.example.entity.SeatStatus;
import com.example.service.ReservationSettler;
import com.example.service.SeatService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class SeatServiceImpl implements SeatService {

    private static final Logger log = LoggerFactory.getLogger(SeatServiceImpl.class);

    @Autowired
    private SeatDao seatDao;

    @Autowired
    private ReservationDao reservationDao;

    @Autowired
    private ReservationSettler settler;

    @Override
    public List<Seat> getSeatsByRoom(Integer roomId) {
        List<Seat> seats = seatDao.findByRoomId(roomId);
        seats.forEach(SeatServiceImpl::hideOccupant);
        return seats;
    }

    @Override
    public Seat getSeatDetail(Integer roomId, Integer seatNumber) {
        Seat seat = seatDao.findByRoomIdAndNumber(roomId, seatNumber);
        if (seat != null) {
            hideOccupant(seat);
        }
        return seat;
    }

    /** 座位接口只对外给"坐没坐人"，不给"坐的是谁"：占用者标识不出接口 */
    private static void hideOccupant(Seat seat) {
        seat.setUserId(null);
    }

    @Override
    public List<Integer> getAllRooms() {
        return seatDao.findAllRooms();
    }

    @Override
    public void updateSeatStatus(Integer seatId, Integer status) {
        seatDao.updateSeatStatus(seatId, status);
    }

    @Override
    public void addSeat(Seat seat) {
        if (seat.getStatus() == null) {
            seat.setStatus(SeatStatus.AVAILABLE.getCode());
        }
        seatDao.insert(seat);
    }

    @Override
    public void updateSeat(Seat seat) {
        seatDao.updateByPrimaryKey(seat);
    }

    @Override
    public void deleteSeat(Integer id) {
        seatDao.deleteByPrimaryKey(id);
    }

    /**
     * 整层批量更新座位状态。
     * 禁用整层（MAINTENANCE）时联动作废该层全部活跃预约（终态保证），
     * 并尽力通知在线用户；恢复可用时无逆向动作。
     */
    @Override
    @Transactional
    public void batchUpdateSeatStatus(Integer roomId, Integer status) {
        if (status != null && status == SeatStatus.MAINTENANCE.getCode()) {
            List<Reservation> actives = reservationDao.findActiveByRoomId(roomId);
            for (Reservation r : actives) {
                // 经结算器：预约作废与座位释放同一事务；通知在提交之后才发
                settler.settle(r, ReservationStatus.ADMIN_RELEASED, "所在楼层被管理员禁用，预约已作废");
            }
            if (!actives.isEmpty()) {
                log.info("整层禁用联动：房间 {} 作废活跃预约 {} 条", roomId, actives.size());
            }
        }
        seatDao.batchUpdateSeatStatus(roomId, status);
    }
}
