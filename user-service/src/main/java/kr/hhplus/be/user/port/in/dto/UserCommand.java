package kr.hhplus.be.user.port.in.dto;

import lombok.*;

import java.util.UUID;

@Getter
@ToString
@RequiredArgsConstructor
public class UserCommand {
    private final UUID userId;

}