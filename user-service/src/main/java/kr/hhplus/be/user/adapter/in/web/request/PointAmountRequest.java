package kr.hhplus.be.user.adapter.in.web.request;

import java.math.BigDecimal;

/** 서비스 간 호출(결제 차감, 보상 환불)에서 쓰는 금액 요청 */
public record PointAmountRequest(
        BigDecimal amount
) {
}
