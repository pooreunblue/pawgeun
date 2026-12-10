package org.example.pawgeun.pet.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.pawgeun.pet.dto.SpeciesResponse;
import org.example.pawgeun.pet.repository.SpeciesRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SpeciesService {

    private final SpeciesRepository speciesRepository;

    public List<SpeciesResponse> getAll() {
        return speciesRepository.findAllByOrderByIdAsc().stream()
                .map(SpeciesResponse::from)
                .toList();
    }
}
