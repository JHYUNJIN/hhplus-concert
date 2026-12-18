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
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;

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

    /**
     * 분석 이벤트 전송 전용 스레드 풀. 결제 요청 스레드와 분리하기 위한 것.
     * 큐(1000건)가 가득 차면 새 작업은 버리고 경고만 남김. 분석 이벤트 때문에 결제 스레드를 막지 않기 위함.
     */
    @Bean(name = "analyticsExecutor")
    public Executor analyticsExecutor() {
        Logger log = LoggerFactory.getLogger(AnalyticsKafkaProducerConfig.class);
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("analytics-publisher-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(1000);
        executor.setRejectedExecutionHandler((task, pool) ->
                log.warn("분석 이벤트 큐가 가득 차 이벤트를 버립니다. queueSize={}", pool.getQueue().size()));
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
