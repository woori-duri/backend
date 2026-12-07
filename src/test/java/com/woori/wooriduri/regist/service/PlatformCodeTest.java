/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 새 플랫폼 등록 때 업종별 다음 플랫폼 코드를 올바르게 정하는지 확인합니다.
 */
package com.woori.wooriduri.regist.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PlatformCodeTest {

    @Test
    void nextCodeFollowsLargestNumberOfSameIndustry() {
        assertThat(PlatformRegistrationLookupService.nextPlatformCode("AIR",
                List.of("PLT-AIR-001", "PLT-AIR-005", "PLT-AIR-003"))).isEqualTo("PLT-AIR-006");
    }

    @Test
    void firstCodeWhenIndustryHasNoPlatform() {
        assertThat(PlatformRegistrationLookupService.nextPlatformCode("PHM", List.of())).isEqualTo("PLT-PHM-001");
    }

    @Test
    void ignoresOtherIndustriesAndNonNumericSuffix() {
        assertThat(PlatformRegistrationLookupService.nextPlatformCode("AIR",
                List.of("PLT-PHM-009", "PLT-AIR-APITEST", "PLT-AIR-002"))).isEqualTo("PLT-AIR-003");
    }
}
