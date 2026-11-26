/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 업종별 등록 템플릿 초안 생성 요청을 처리합니다.
 */
package com.woori.wooriduri.regist.controller;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.woori.wooriduri.regist.service.IndustryTemplateService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/industry-templates")
public class IndustryTemplateController {
    private final IndustryTemplateService service;
    public IndustryTemplateController(IndustryTemplateService service) { this.service = service; }
    public record GenerateRequest(@NotBlank @Size(max = 100) @JsonAlias("industryName") String industry_name) { }
    @PostMapping("/generate")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> generate(@Valid @RequestBody GenerateRequest request) {
        return service.generate(request.industry_name());
    }
}
