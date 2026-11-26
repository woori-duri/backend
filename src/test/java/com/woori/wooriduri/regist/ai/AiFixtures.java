/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 템플릿 검증 테스트에서 사용하는 가상 데이터를 제공합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.entity.Industry;
import com.woori.wooriduri.regist.entity.Law;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import java.time.LocalDate;

/** Synthetic data exists in memory only. Never seed this into an application DB. */
public final class AiFixtures {
    public static Industry industry() {
        var i = new Industry(); i.setIndustryId(1L); i.setIndustryCode("ACCOMMODATION"); i.setIndustryName("숙박"); return i;
    }
    public static Law law() {
        var l = new Law(); l.setLawId(91L); l.setCategory("ACCOMMODATION"); l.setLawType("TEST");
        l.setLawName("SYNTHETIC TEST ONLY"); l.setProvision("테스트 조문"); l.setVersionLabel("fixture-v1");
        l.setEffectiveFrom(LocalDate.of(2020,1,1)); l.setVerifiedAt(LocalDate.of(2020,1,1));
        l.setSourceText("가상 단위 테스트 원문. 실제 법령이 아님."); l.setSourceUrl("https://example.invalid/test"); return l;
    }
    public static ObjectNode json() {
        return (ObjectNode) new ObjectMapper().readTree("""
        {
          "recipients":{"options":["MERCHANT","PLATFORM"],"selected":["MERCHANT"],
            "basis":{"origin":"AI_RECOMMENDATION","reason":"검토용 제안","law_ids":[],"needs_review":true}},
          "fee_policy":{"rate":null,"min":null,"max":null,
            "basis":{"origin":"UNVERIFIED","reason":"근거 없음","law_ids":[],"needs_review":true}},
          "confirm_rule":{"source":"PLATFORM","event":"CHECKOUT","delay_days":0,
            "basis":{"origin":"AI_RECOMMENDATION","reason":"검토용 제안","law_ids":[],"needs_review":true}},
          "settlement_cycle":{"payout_days":7,"day_type":"BUSINESS_DAY",
            "basis":{"origin":"AI_RECOMMENDATION","reason":"검토용 제안","law_ids":[],"needs_review":true}},
          "refund_policy":{"refund_deadline_days":null,"day_type":null,
            "basis":{"origin":"UNVERIFIED","reason":"검토 필요","law_ids":[],"needs_review":true},
            "groups":[{"group_key":"TEST","group_name":"테스트 전용","conditions":[{
              "rule_id":"TEST_1","condition":"가상 취소 조건","responsible_party":"CONSUMER",
              "legal_standard":"가상 단위 테스트 기준",
              "basis":{"origin":"DISPUTE_STANDARD","reason":"검증 테스트","law_ids":[91],"needs_review":true},
              "exceptions":["담당자 검토 필요"]}]}]},
          "custom_fields":[{"key":"peak","name":"성수기","format":"date_range","required":true,"value":null,
            "basis":{"origin":"UNVERIFIED","reason":"확정 필요","law_ids":[],"needs_review":true}}],
          "law_refs":[{"law_id":91,"provision":"테스트 조문","version_label":"fixture-v1"}]
        }
        """);
    }
}
