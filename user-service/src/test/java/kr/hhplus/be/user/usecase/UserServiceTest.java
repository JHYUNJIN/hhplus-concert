package kr.hhplus.be.user.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.hhplus.be.user.common.exception.CustomException;
import kr.hhplus.be.user.common.exception.ErrorCode;
import kr.hhplus.be.user.domain.User;
import kr.hhplus.be.user.port.out.UserRepository;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @InjectMocks
    private UserService userService;

    @Mock
    private UserRepository userRepository;

    private final UUID userId = UUID.randomUUID();

    private User userWith(long amount) {
        return new User(userId, BigDecimal.valueOf(amount), LocalDateTime.now(), LocalDateTime.now());
    }

    @Test
    @DisplayName("차감: 잔액이 충분하면 차감 후 잔액을 반환한다")
    void usePoint_success() {
        when(userRepository.usePoint(userId, BigDecimal.valueOf(50_000))).thenReturn(1);
        when(userRepository.findById(userId)).thenReturn(Optional.of(userWith(470_000)));

        User result = userService.usePoint(userId, BigDecimal.valueOf(50_000));

        assertThat(result.amount()).isEqualByComparingTo("470000");
    }

    @Test
    @DisplayName("차감: 유저가 있고 반영된 행이 없으면 잔액 부족이다")
    void usePoint_insufficientBalance() {
        when(userRepository.usePoint(userId, BigDecimal.valueOf(50_000))).thenReturn(0);
        when(userRepository.existsById(userId)).thenReturn(true);

        assertThatThrownBy(() -> userService.usePoint(userId, BigDecimal.valueOf(50_000)))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE));
    }

    @Test
    @DisplayName("차감: 유저가 없으면 USER_NOT_FOUND")
    void usePoint_userNotFound() {
        when(userRepository.usePoint(userId, BigDecimal.valueOf(50_000))).thenReturn(0);
        when(userRepository.existsById(userId)).thenReturn(false);

        assertThatThrownBy(() -> userService.usePoint(userId, BigDecimal.valueOf(50_000)))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));
    }

    @Test
    @DisplayName("차감: 0 이하 금액과 null은 저장소를 호출하지 않고 거절한다")
    void usePoint_invalidAmount() {
        for (BigDecimal invalid : new BigDecimal[] {BigDecimal.ZERO, BigDecimal.valueOf(-1), null}) {
            assertThatThrownBy(() -> userService.usePoint(userId, invalid))
                    .isInstanceOfSatisfying(CustomException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_USE_AMOUNT));
        }
        verify(userRepository, never()).usePoint(any(), any());
    }

    @Test
    @DisplayName("환불: 최소 충전 금액보다 작아도 차감했던 금액을 그대로 되돌린다")
    void refundPoint_success() {
        when(userRepository.chargePoint(userId, BigDecimal.valueOf(500))).thenReturn(1);
        when(userRepository.findById(userId)).thenReturn(Optional.of(userWith(520_500)));

        User result = userService.refundPoint(userId, BigDecimal.valueOf(500));

        assertThat(result.amount()).isEqualByComparingTo("520500");
    }

    @Test
    @DisplayName("환불: 유저가 없으면 USER_NOT_FOUND")
    void refundPoint_userNotFound() {
        when(userRepository.chargePoint(userId, BigDecimal.valueOf(50_000))).thenReturn(0);

        assertThatThrownBy(() -> userService.refundPoint(userId, BigDecimal.valueOf(50_000)))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));
    }

    @Test
    @DisplayName("환불: 0 이하 금액과 null은 거절한다")
    void refundPoint_invalidAmount() {
        for (BigDecimal invalid : new BigDecimal[] {BigDecimal.ZERO, BigDecimal.valueOf(-1), null}) {
            assertThatThrownBy(() -> userService.refundPoint(userId, invalid))
                    .isInstanceOfSatisfying(CustomException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_CHARGE_AMOUNT));
        }
        verify(userRepository, never()).chargePoint(any(), any());
    }
}
