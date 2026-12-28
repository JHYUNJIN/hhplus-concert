package kr.hhplus.be.server.external;

import java.math.BigDecimal;
import java.util.UUID;

/** user-service가 잔액 조회, 충전, 차감, 환불에 공통으로 내려주는 응답 */
record UserPointResponse(UUID userId, BigDecimal amount) {
}
