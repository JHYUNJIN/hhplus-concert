package kr.hhplus.be.user.usecase;

import kr.hhplus.be.user.common.exception.CustomException;
import kr.hhplus.be.user.common.exception.ErrorCode;
import kr.hhplus.be.user.domain.User;
import kr.hhplus.be.user.port.out.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class UserService {

    private static final BigDecimal MIN_CHARGE_POINT = BigDecimal.valueOf(1000);

    private final UserRepository userRepository;

    // 유저 생성
    @Transactional
    public User createUser(User user) throws CustomException {
        if (user == null) {
            log.warn("유저 생성 실패 - 유저 정보가 유효하지 않음");
            throw new CustomException(ErrorCode.INVALID_USER_DATA);
        }

        return userRepository.save(user);
    }

    public User getUser(UUID userId) throws CustomException {
        return findUser(userId);
    }

    @Transactional
    public User chargePoint(UUID userId, BigDecimal point) throws CustomException {
        // 1. 사전 검증 (락 없이)
        if (point.compareTo(MIN_CHARGE_POINT) < 0) {
            throw new CustomException(ErrorCode.NOT_ENOUGH_MIN_CHARGE_POINT);
        }

        // 2. 업데이트 (락 시간 최소화)
        int updatedRows = userRepository.chargePoint(userId, point);

        if (updatedRows == 0) {
            throw new CustomException(ErrorCode.CHARGE_FAILED);
        }

        // 3. 결과 반환
        return userRepository.findById(userId).orElseThrow();
    }

    /** 결제 차감. 잔액 확인과 차감을 한 문장으로 처리해 동시 결제에도 잔액이 음수가 되지 않는다. */
    @Transactional
    public User usePoint(UUID userId, BigDecimal amount) throws CustomException {
        if (amount == null || amount.signum() <= 0) {
            throw new CustomException(ErrorCode.INVALID_USE_AMOUNT);
        }

        if (userRepository.usePoint(userId, amount) == 0) {
            // 반영된 행이 없으면 유저가 없거나 잔액이 부족한 경우다.
            if (!userRepository.existsById(userId)) {
                throw new CustomException(ErrorCode.USER_NOT_FOUND);
            }
            log.warn("잔액 부족: USER_ID - {}, 요청 금액 - {}", userId, amount);
            throw new CustomException(ErrorCode.INSUFFICIENT_BALANCE);
        }

        return userRepository.findById(userId).orElseThrow();
    }

    /** 결제 실패 보상 환불. 최소 충전 금액 제한 없이 차감했던 금액을 그대로 되돌린다. */
    @Transactional
    public User refundPoint(UUID userId, BigDecimal amount) throws CustomException {
        if (amount == null || amount.signum() <= 0) {
            throw new CustomException(ErrorCode.INVALID_CHARGE_AMOUNT);
        }

        if (userRepository.chargePoint(userId, amount) == 0) {
            throw new CustomException(ErrorCode.USER_NOT_FOUND);
        }

        return userRepository.findById(userId).orElseThrow();
    }

    private User findUser(UUID userId) throws CustomException {
        try {
            return userRepository.findById(userId)
                    .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));
        } catch (CustomException e) {
            log.warn("유저 조회 실패: USER_ID - {}", userId);
            throw e;
        }
    }
}
