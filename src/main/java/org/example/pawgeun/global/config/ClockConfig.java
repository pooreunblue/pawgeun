package org.example.pawgeun.global.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * "오늘"의 기준. 서버가 어느 나라에서 돌든 사용자는 한국에 있으므로 Asia/Seoul로 고정한다.
 * LocalDate.now()를 곳곳에서 직접 부르지 않고 이 Clock을 주입받아 쓴다.
 */
@Configuration
public class ClockConfig {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    @Bean
    public Clock clock() {
        return Clock.system(ZONE);
    }
}
