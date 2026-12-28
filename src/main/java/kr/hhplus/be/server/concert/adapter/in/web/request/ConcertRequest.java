package kr.hhplus.be.server.concert.adapter.in.web.request;

import kr.hhplus.be.server.concert.domain.Concert;
import lombok.Builder;

@Builder
public record ConcertRequest(
    String title,
    String artist,
    String openTime // ISO-8601 (예: 2026-12-20T10:00:00). 생략하면 생성 시각으로 바로 오픈한다.
) {
    public static ConcertRequest from(Concert concert) {
        return ConcertRequest.builder()
                .title(concert.title())
                .artist(concert.artist())
                .build();
    }
}
