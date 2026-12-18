package kr.hhplus.be.server.external.analytics.adapter.out;

import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;
import kr.hhplus.be.server.payment.port.out.PaymentAnalyticsPublisher;
import lombok.extern.slf4j.Slf4j;
import org.apache.avro.generic.GenericRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Slf4j
@Component
@ConditionalOnProperty(name = "analytics.avro.enabled", havingValue = "true")
public class KafkaPaymentAnalyticsPublisher implements PaymentAnalyticsPublisher {

    private final KafkaTemplate<String, GenericRecord> analyticsKafkaTemplate;
    private final String topic;

    public KafkaPaymentAnalyticsPublisher(KafkaTemplate<String, GenericRecord> analyticsKafkaTemplate,
                                          @Value("${analytics.avro.topic}") String topic) {
        this.analyticsKafkaTemplate = analyticsKafkaTemplate;
        this.topic = topic;
    }

    @Override
    public void publishPaymentSuccess(PaymentTransactionResult result, Instant occurredAt) {
        String key = result.payment().id().toString();
        try {
            analyticsKafkaTemplate.send(topic, key, PaymentSuccessAvroMapper.toRecord(result, occurredAt))
                    .whenComplete((sendResult, error) -> {
                        if (error != null) {
                            log.error("분석 이벤트 발행 실패. Topic: {}, Key: {}", topic, key, error);
                        }
                    });
        } catch (Exception e) {
            // 분석 발행 실패가 결제를 막으면 안 됨
            log.error("분석 이벤트 생성 또는 발행 실패. Topic: {}, Key: {}", topic, key, e);
        }
    }
}
