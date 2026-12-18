package kr.hhplus.be.server.payment.port.out;

import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;

import java.time.Instant;

/**
 * 결제 성공을 분석 파이프라인(Kafka → Iceberg → StarRocks)으로 내보내는 포트.
 * 시각은 시간대가 없는 LocalDateTime 대신 UTC 기준 Instant로 받음.
 * 분석 발행이 실패해도 결제 흐름에는 영향을 주지 않아야 하므로 구현체는 예외를 밖으로 던지지 않음.
 */
public interface PaymentAnalyticsPublisher {

    void publishPaymentSuccess(PaymentTransactionResult result, Instant occurredAt);
}
