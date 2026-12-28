package kr.hhplus.be.user.adapter.in.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import kr.hhplus.be.user.common.exception.CustomException;
import kr.hhplus.be.user.common.exception.ErrorCode;
import kr.hhplus.be.user.common.exception.GlobalExceptionHandler;
import kr.hhplus.be.user.domain.User;
import kr.hhplus.be.user.usecase.UserService;

/**
 * 앱(UserApiClient)이 의존하는 계약을 고정한다.
 * 응답은 모든 엔드포인트에서 {"userId","amount"}, 차감/환불 요청은 {"amount"}, 충전 요청은 {"point"}.
 */
@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock
    private UserService userService;

    @InjectMocks
    private UserController userController;

    private MockMvc mockMvc;
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(userController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private User userWith(long amount) {
        return new User(userId, BigDecimal.valueOf(amount), LocalDateTime.now(), LocalDateTime.now());
    }

    @Test
    @DisplayName("잔액 조회는 userId와 amount를 담은 객체를 반환한다")
    void getBalance() throws Exception {
        when(userService.getUser(userId)).thenReturn(userWith(520_000));

        mockMvc.perform(get("/api/v1/users/{id}/balance", userId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.amount").value(520000));
    }

    @Test
    @DisplayName("차감 요청은 {amount}를 받고 차감 후 잔액 객체를 반환한다")
    void use() throws Exception {
        when(userService.usePoint(userId, new BigDecimal("50000"))).thenReturn(userWith(470_000));

        mockMvc.perform(post("/api/v1/users/{id}/use", userId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":50000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(470000));
    }

    @Test
    @DisplayName("잔액 부족은 400이다 (앱이 400을 INSUFFICIENT_BALANCE로 해석한다)")
    void use_insufficientBalance() throws Exception {
        when(userService.usePoint(userId, new BigDecimal("50000")))
                .thenThrow(new CustomException(ErrorCode.INSUFFICIENT_BALANCE));

        mockMvc.perform(post("/api/v1/users/{id}/use", userId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":50000}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("없는 유저는 404다 (앱이 404를 USER_NOT_FOUND로 해석한다)")
    void use_userNotFound() throws Exception {
        when(userService.usePoint(userId, new BigDecimal("50000")))
                .thenThrow(new CustomException(ErrorCode.USER_NOT_FOUND));

        mockMvc.perform(post("/api/v1/users/{id}/use", userId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":50000}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("환불 요청은 {amount}를 받고 환불 후 잔액 객체를 반환한다")
    void refund() throws Exception {
        when(userService.refundPoint(userId, new BigDecimal("50000"))).thenReturn(userWith(520_000));

        mockMvc.perform(post("/api/v1/users/{id}/refund", userId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":50000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(520000));
    }

    @Test
    @DisplayName("충전 요청은 {point}를 받는다")
    void charge() throws Exception {
        when(userService.chargePoint(userId, new BigDecimal("10000"))).thenReturn(userWith(530_000));

        mockMvc.perform(post("/api/v1/users/{id}/points", userId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"point\":10000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(530000));
    }
}
