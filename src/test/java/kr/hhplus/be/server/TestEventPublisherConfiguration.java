package kr.hhplus.be.server;

import kr.hhplus.be.server.common.event.Event;
import kr.hhplus.be.server.common.event.EventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 테스트에서는 이벤트를 Kafka로 발행하지 않음.
 * 로컬 Kafka가 떠 있으면 컨슈머(보상 처리 등)가 테스트 데이터를 바꿔 결과가 달라질 수 있고,
 * 없으면 발행에서 대기하기 때문에 테스트 결과가 환경에 따라 달라짐.
 */
@Configuration
class TestEventPublisherConfiguration {

    @Bean
    @Primary
    EventPublisher noOpEventPublisher() {
        return new EventPublisher() {
            @Override
            public <T extends Event> void publish(T event) {
                // 발행하지 않음
            }
        };
    }
}
