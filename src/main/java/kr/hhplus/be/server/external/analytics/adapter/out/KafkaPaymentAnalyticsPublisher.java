package kr.hhplus.be.server.external.analytics.adapter.out;

import kr.hhplus.be.server.payment.port.in.dto.PaymentTransactionResult;
import kr.hhplus.be.server.payment.port.out.PaymentAnalyticsPublisher;
import lombok.extern.slf4j.Slf4j;
import org.apache.avro.generic.GenericRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.Executor;

@Slf4j
@Component
@ConditionalOnProperty(name = "analytics.avro.enabled", havingValue = "true")
public class KafkaPaymentAnalyticsPublisher implements PaymentAnalyticsPublisher {

    private final KafkaTemplate<String, GenericRecord> analyticsKafkaTemplate;
    private final Executor analyticsExecutor;
    private final String topic;

    public KafkaPaymentAnalyticsPublisher(KafkaTemplate<String, GenericRecord> analyticsKafkaTemplate,
                                          @Qualifier("analyticsExecutor") Executor analyticsExecutor,
                                          @Value("${analytics.avro.topic}") String topic) {
        this.analyticsKafkaTemplate = analyticsKafkaTemplate;
        this.analyticsExecutor = analyticsExecutor;
        this.topic = topic;
    }

    /**
     * 결제 요청 스레드에서는 작업을 큐에 넣기만 하고 바로 돌아옴.
     * Avro 변환, 스키마 레지스트리 조회, Kafka 전송은 별도 스레드 풀(analyticsExecutor)에서 처리함.
     */
    @Override
    public void publishPaymentSuccess(PaymentTransactionResult result, Instant occurredAt) {
        try {
            analyticsExecutor.execute(() -> send(result, occurredAt));
        } catch (Exception e) {
            // 큐가 가득 차 거절돼도 결제를 막으면 안 됨(이 분석 이벤트는 버려짐)
            log.error("분석 이벤트 작업 등록 실패. Topic: {}", topic, e);
        }
    }

    private void send(PaymentTransactionResult result, Instant occurredAt) {
        String key = null;
        try {
            key = result.payment().id().toString();
            String sendKey = key;
            analyticsKafkaTemplate.send(topic, key, PaymentSuccessAvroMapper.toRecord(result, occurredAt))
                    .whenComplete((sendResult, error) -> {
                        if (error != null) {
                            log.error("분석 이벤트 발행 실패. Topic: {}, Key: {}", topic, sendKey, error);
                        }
                    });
        } catch (Exception e) {
            log.error("분석 이벤트 생성 또는 발행 실패. Topic: {}, Key: {}", topic, key, e);
        }
    }
}
