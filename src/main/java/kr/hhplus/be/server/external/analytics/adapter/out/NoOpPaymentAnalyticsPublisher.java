package kr.hhplus.be.server.external.analytics.adapter.out;

import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;
import kr.hhplus.be.server.payment.port.out.PaymentAnalyticsPublisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** analytics.avro.enabled가 true가 아니면(기본) 분석 이벤트를 발행하지 않음 */
@Component
@ConditionalOnProperty(name = "analytics.avro.enabled", havingValue = "false", matchIfMissing = true)
public class NoOpPaymentAnalyticsPublisher implements PaymentAnalyticsPublisher {

    @Override
    public void publishPaymentSuccess(PaymentTransactionResult result, Instant occurredAt) {
        // 발행하지 않음
    }
}
