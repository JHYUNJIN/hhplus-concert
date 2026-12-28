package kr.hhplus.be.server.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;

import kr.hhplus.be.server.common.exception.CustomException;
import kr.hhplus.be.server.common.exception.ErrorCode;
import reactor.core.publisher.Mono;

/**
 * user-service와의 HTTP 계약 테스트.
 * 실제 user-service 응답 형식({"userId","amount"})을 흉내 낸 응답으로 요청 경로, 본문, 응답 해석을 검증한다.
 */
class UserApiClientTest {

    private final UUID userId = UUID.randomUUID();

    private UserApiClient clientReturning(HttpStatus status, String body, AtomicReference<ClientRequest> captured) {
        ExchangeFunction exchange = request -> {
            captured.set(request);
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(body)
                    .build());
        };
        WebClient webClient = WebClient.builder().baseUrl("http://user-service").exchangeFunction(exchange).build();
        return new UserApiClient(webClient);
    }

    @Test
    @DisplayName("잔액 조회: {userId, amount} 응답에서 amount를 꺼낸다")
    void getUserBalance() {
        var captured = new AtomicReference<ClientRequest>();
        UserApiClient client = clientReturning(HttpStatus.OK,
                "{\"userId\":\"" + userId + "\",\"amount\":520000}", captured);

        BigDecimal balance = client.getUserBalance(userId).block();

        assertThat(balance).isEqualByComparingTo("520000");
        assertThat(captured.get().url().getPath()).isEqualTo("/api/v1/users/" + userId + "/balance");
        assertThat(captured.get().method().name()).isEqualTo("GET");
    }

    @Test
    @DisplayName("차감: /use 로 {amount} 를 보내고 차감 후 잔액을 받는다")
    void useUserBalance() {
        var captured = new AtomicReference<ClientRequest>();
        var sentBody = new AtomicReference<String>();
        UserApiClient client = clientCapturingBody(HttpStatus.OK,
                "{\"userId\":\"" + userId + "\",\"amount\":470000}", captured, sentBody);

        BigDecimal balance = client.useUserBalance(userId, new BigDecimal("50000")).block();

        assertThat(balance).isEqualByComparingTo("470000");
        assertThat(captured.get().url().getPath()).isEqualTo("/api/v1/users/" + userId + "/use");
        assertThat(sentBody.get()).isEqualTo("{\"amount\":50000}");
    }

    @Test
    @DisplayName("환불: /refund 로 {amount} 를 보낸다")
    void refundUserBalance() {
        var captured = new AtomicReference<ClientRequest>();
        var sentBody = new AtomicReference<String>();
        UserApiClient client = clientCapturingBody(HttpStatus.OK,
                "{\"userId\":\"" + userId + "\",\"amount\":520000}", captured, sentBody);

        BigDecimal balance = client.refundUserBalance(userId, new BigDecimal("50000")).block();

        assertThat(balance).isEqualByComparingTo("520000");
        assertThat(captured.get().url().getPath()).isEqualTo("/api/v1/users/" + userId + "/refund");
        assertThat(sentBody.get()).isEqualTo("{\"amount\":50000}");
    }

    @Test
    @DisplayName("충전: user-service의 /points 로 {point} 를 보낸다")
    void chargeUserBalance() {
        var captured = new AtomicReference<ClientRequest>();
        var sentBody = new AtomicReference<String>();
        UserApiClient client = clientCapturingBody(HttpStatus.OK,
                "{\"userId\":\"" + userId + "\",\"amount\":530000}", captured, sentBody);

        BigDecimal balance = client.chargeUserBalance(userId, new BigDecimal("10000")).block();

        assertThat(balance).isEqualByComparingTo("530000");
        assertThat(captured.get().url().getPath()).isEqualTo("/api/v1/users/" + userId + "/points");
        assertThat(sentBody.get()).isEqualTo("{\"point\":10000}");
    }

    @Test
    @DisplayName("차감 400은 잔액 부족, 404는 사용자 없음으로 해석한다")
    void useUserBalance_errors() {
        var captured = new AtomicReference<ClientRequest>();

        assertThatThrownBy(() -> clientReturning(HttpStatus.BAD_REQUEST, "{\"code\":\"U002\"}", captured)
                .useUserBalance(userId, BigDecimal.TEN).block())
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE));

        assertThatThrownBy(() -> clientReturning(HttpStatus.NOT_FOUND, "{\"code\":\"U001\"}", captured)
                .useUserBalance(userId, BigDecimal.TEN).block())
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));
    }

    // 직렬화된 요청 본문을 읽기 위해 ExchangeFunction 안에서 BodyInserter를 실제로 쓰게 한다.
    private UserApiClient clientCapturingBody(HttpStatus status, String responseBody,
                                              AtomicReference<ClientRequest> captured,
                                              AtomicReference<String> sentBody) {
        ExchangeFunction exchange = request -> {
            captured.set(request);
            var out = new org.springframework.mock.http.client.reactive.MockClientHttpRequest(
                    request.method(), request.url());
            return request.body()
                    .insert(out, new BodyInserterContext())
                    .then(Mono.defer(() -> out.getBodyAsString().doOnNext(sentBody::set).then(Mono.just(
                            ClientResponse.create(status)
                                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                    .body(responseBody)
                                    .build()))));
        };
        WebClient webClient = WebClient.builder().baseUrl("http://user-service").exchangeFunction(exchange).build();
        return new UserApiClient(webClient);
    }

    private static class BodyInserterContext implements org.springframework.web.reactive.function.BodyInserter.Context {
        @Override
        public java.util.List<org.springframework.http.codec.HttpMessageWriter<?>> messageWriters() {
            return org.springframework.web.reactive.function.client.ExchangeStrategies.withDefaults().messageWriters();
        }

        @Override
        public java.util.Optional<org.springframework.http.server.reactive.ServerHttpRequest> serverRequest() {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.Map<String, Object> hints() {
            return java.util.Map.of();
        }
    }
}
