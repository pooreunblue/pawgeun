package org.example.pawgeun.pet.controller;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.pawgeun.pet.dto.SpeciesResponse;
import org.example.pawgeun.pet.service.SpeciesService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인 없이 조회할 수 있다(SecurityConfig의 permitAll). 가입 전 화면에서도 종을 보여 줄 수 있게. */
@RestController
@RequestMapping("/api/species")
@RequiredArgsConstructor
public class SpeciesController {

    private final SpeciesService speciesService;

    @GetMapping
    public List<SpeciesResponse> list() {
        return speciesService.getAll().stream().map(SpeciesResponse::from).toList();
    }
}
