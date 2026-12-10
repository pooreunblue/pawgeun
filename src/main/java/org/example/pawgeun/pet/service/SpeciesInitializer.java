package org.example.pawgeun.pet.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.pawgeun.pet.domain.Species;
import org.example.pawgeun.pet.repository.SpeciesRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 서버가 뜰 때 기준 데이터(종)를 넣는다. 이미 있는 코드는 건너뛰므로 몇 번을 실행해도 결과가 같다(멱등).
 * 종을 추가하려면 DEFAULTS에 한 줄을 더한다. Flyway를 도입하면 마이그레이션 스크립트로 옮긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SpeciesInitializer implements ApplicationRunner {

    /** 첫 월드는 강아지 하나로 시작한다(docs/design/overview.md 5절). */
    static final List<Default> DEFAULTS = List.of(
            new Default("DOG", "강아지"));

    record Default(String code, String name) {
    }

    private final SpeciesRepository speciesRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (Default species : DEFAULTS) {
            if (!speciesRepository.existsByCode(species.code())) {
                speciesRepository.save(new Species(species.code(), species.name()));
                log.info("종 추가: {}", species.code());
            }
        }
    }
}
