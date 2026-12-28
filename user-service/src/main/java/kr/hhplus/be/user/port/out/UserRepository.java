package kr.hhplus.be.user.port.out;

import kr.hhplus.be.user.domain.User;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository {
    User save(User user);
    Optional<User> findById(UUID userId);

    boolean existsById(UUID userId);
    int chargePoint(UUID userId, BigDecimal amount);

    /** 잔액이 amount 이상일 때만 차감하고, 반영된 행 수를 반환한다. */
    int usePoint(UUID userId, BigDecimal amount);

    void deleteAll();
}
