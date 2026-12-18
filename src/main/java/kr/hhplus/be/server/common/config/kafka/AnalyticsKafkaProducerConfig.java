// 분석용 Avro 이벤트를 발행하기 위한 Kafka 설정. analytics.avro.enabled=true일 때만 만들어짐.
package kr.hhplus.be.server.common.config.kafka;

import io.confluent.kafka.serializers.KafkaAvroSerializer;
import org.apache.avro.generic.GenericRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

import java.util.HashMap;
import java.util.Map;

@Configuration
@ConditionalOnProperty(name = "analytics.avro.enabled", havingValue = "true")
public class AnalyticsKafkaProducerConfig {

    @Bean
    public ProducerFactory<String, GenericRecord> analyticsProducerFactory(
            @Value("${spring.kafka.bootstrap-servers}") String bootstrapServers,
            @Value("${analytics.avro.schema-registry-url}") String schemaRegistryUrl) {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, KafkaAvroSerializer.class);
        props.put("schema.registry.url", schemaRegistryUrl);
        // 브로커나 레지스트리 문제로 결제 요청 스레드가 오래 막히지 않도록 제한함
        props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 3000);
        return new DefaultKafkaProducerFactory<>(props);
    }

    @Bean
    public KafkaTemplate<String, GenericRecord> analyticsKafkaTemplate(
            ProducerFactory<String, GenericRecord> analyticsProducerFactory) {
        return new KafkaTemplate<>(analyticsProducerFactory);
    }
}
