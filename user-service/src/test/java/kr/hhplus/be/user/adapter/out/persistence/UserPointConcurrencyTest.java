package kr.hhplus.be.user.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import kr.hhplus.be.user.common.exception.CustomException;
import kr.hhplus.be.user.common.exception.ErrorCode;
import kr.hhplus.be.user.domain.User;
import kr.hhplus.be.user.usecase.UserService;

/** 실제 MySQL에서 같은 유저의 동시 차감이 잔액을 음수로 만들지 않는지 확인한다. */
@Testcontainers
@SpringBootTest(properties = {
        "spring.cloud.config.enabled=false",
        "spring.cloud.config.import-check.enabled=false",
        "eureka.client.enabled=false",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create"
})
class UserPointConcurrencyTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired
    private UserService userService;

    @Test
    @DisplayName("잔액 100,000에서 30,000씩 10건을 동시에 차감하면 3건만 성공하고 잔액은 10,000이다")
    void concurrentUse() throws Exception {
        User user = userService.createUser(
                new User(BigDecimal.valueOf(100_000), LocalDateTime.now(), LocalDateTime.now()));
        UUID userId = user.id();

        int threads = 10;
        AtomicInteger success = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            var latch = new java.util.concurrent.CountDownLatch(1);
            var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    latch.await();
                    try {
                        userService.usePoint(userId, BigDecimal.valueOf(30_000));
                        success.incrementAndGet();
                    } catch (CustomException e) {
                        if (e.getErrorCode() == ErrorCode.INSUFFICIENT_BALANCE) {
                            insufficient.incrementAndGet();
                        } else {
                            throw e;
                        }
                    }
                    return null;
                }));
            }
            latch.countDown();
            for (var f : futures) {
                f.get();
            }
        } finally {
            pool.shutdown();
        }

        assertThat(success.get()).isEqualTo(3);
        assertThat(insufficient.get()).isEqualTo(7);
        assertThat(userService.getUser(userId).amount()).isEqualByComparingTo("10000");
    }

    @Test
    @DisplayName("차감 후 환불하면 잔액이 원래대로 돌아온다")
    void useThenRefund() {
        User user = userService.createUser(
                new User(BigDecimal.valueOf(50_000), LocalDateTime.now(), LocalDateTime.now()));

        userService.usePoint(user.id(), BigDecimal.valueOf(50_000));
        assertThat(userService.getUser(user.id()).amount()).isEqualByComparingTo("0");

        userService.refundPoint(user.id(), BigDecimal.valueOf(50_000));
        assertThat(userService.getUser(user.id()).amount()).isEqualByComparingTo("50000");
    }
}
