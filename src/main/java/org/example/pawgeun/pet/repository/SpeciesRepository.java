package org.example.pawgeun.pet.repository;

import java.util.List;
import java.util.Optional;
import org.example.pawgeun.pet.domain.Species;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SpeciesRepository extends JpaRepository<Species, Long> {

    Optional<Species> findByCode(String code);

    boolean existsByCode(String code);

    List<Species> findAllByOrderByIdAsc();
}
