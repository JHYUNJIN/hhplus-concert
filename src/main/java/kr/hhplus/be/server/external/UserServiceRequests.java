package kr.hhplus.be.server.external;

import java.math.BigDecimal;

/** user-service 요청 본문. 필드명은 user-service의 요청 레코드와 같아야 한다. */
record ChargePointRequest(BigDecimal point) {
}

record PointAmountRequest(BigDecimal amount) {
}
