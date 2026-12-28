package kr.hhplus.be.user.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Optional;

public interface JpaUserRepository extends JpaRepository<UserEntity, String> {

    Optional<UserEntity> findById(String id);

    @Modifying
    @Query("UPDATE UserEntity u SET u.amount = u.amount + :amount WHERE u.id = :userId")
    int chargePoint(@Param("userId") String userId, @Param("amount") BigDecimal amount);

    // 잔액이 충분할 때만 차감한다. 조건과 차감이 한 문장이라 같은 유저의 동시 차감에도 음수가 되지 않는다.
    @Modifying
    @Query("UPDATE UserEntity u SET u.amount = u.amount - :amount WHERE u.id = :userId AND u.amount >= :amount")
    int usePoint(@Param("userId") String userId, @Param("amount") BigDecimal amount);
}
