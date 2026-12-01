/**
 * 담당자: 김수아
 * 날짜: 2026-12-01
 * 기능: 원본 플랫폼과 은행 측 입점사·계약을 등록 화면에 조회합니다.
 */
package com.woori.wooriduri.regist.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PlatformRegistrationLookupService {
    private final JdbcTemplate platformJdbc;
    private final JdbcTemplate bankJdbc;

    public PlatformRegistrationLookupService(
            @Qualifier("platformJdbcTemplate") JdbcTemplate platformJdbc,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbc) {
        this.platformJdbc = platformJdbc;
        this.bankJdbc = bankJdbc;
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 플랫폼명으로 원본 플랫폼을 찾고 은행 업종 ID와 연결합니다.
     */
    public List<Map<String, Object>> findPlatforms(String name, String industryCode) {
        if (name == null || name.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "플랫폼명을 입력해 주세요.");
        }
        String query = name.trim();
        if (query.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "플랫폼명은 100자 이내로 입력해 주세요.");
        }

        String requestedIndustry = industryCode == null || industryCode.isBlank() ? null : industryCode.trim();
        List<Map<String, Object>> platforms = platformJdbc.query(
                "SELECT p.platform_id, p.platform_code, p.platform_name, p.industry_code, " +
                        "(SELECT COUNT(*) FROM platform_db.platform_seller s " +
                        "WHERE s.platform_key = p.platform_key) AS merchant_count " +
                        "FROM platform_db.platform_company p " +
                        "WHERE p.platform_name LIKE CONCAT('%', ?, '%') " +
                        "AND (? IS NULL OR p.industry_code = ?) " +
                        "ORDER BY p.platform_name, p.platform_code LIMIT 50",
                (rs, rowNum) -> {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("platform_id", rs.getString("platform_id"));
                    result.put("platform_code", rs.getString("platform_code"));
                    result.put("platform_name", rs.getString("platform_name"));
                    result.put("industry_code", rs.getString("industry_code"));
                    result.put("merchant_count", rs.getLong("merchant_count"));
                    return result;
                }, query, requestedIndustry, requestedIndustry);
        for (var platform : platforms) {
            var bankRows = bankJdbc.query(
                    "SELECT p.platform_id, p.industry_id, p.status, i.industry_code, i.industry_name " +
                            "FROM bank_settlement_db.platform p " +
                            "JOIN bank_settlement_db.industry i ON i.industry_id = p.industry_id " +
                            "WHERE p.platform_code = ?",
                    (rs, rowNum) -> {
                        Map<String, Object> result = new LinkedHashMap<>();
                        result.put("bank_platform_id", rs.getLong("platform_id"));
                        result.put("industry_id", rs.getLong("industry_id"));
                        result.put("bank_status", rs.getString("status"));
                        result.put("bank_industry_code", rs.getString("industry_code"));
                        result.put("industry_name", rs.getString("industry_name"));
                        return result;
                    },
                    platform.get("platform_code"));
            if (!bankRows.isEmpty()) {
                var bankPlatform = bankRows.get(0);
                if (platform.get("industry_code").equals(bankPlatform.get("bank_industry_code"))) {
                    platform.putAll(bankPlatform);
                } else {
                    platform.put("industry_mapping_mismatch", true);
                }
            }
        }
        return platforms;
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-01
     * 기능: 원본 플랫폼의 입점사와 각 입점사의 공통·개별 계약 현황을 조회합니다.
     */
    public Map<String, Object> findMerchants(String platformId) {
        if (platformId == null || platformId.isBlank() || platformId.length() > 64) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "플랫폼 ID를 확인해 주세요.");
        }
        var source = platformJdbc.query(
                "SELECT platform_key, platform_id, platform_code, platform_name " +
                        "FROM platform_db.platform_company WHERE platform_id = ?",
                (rs, rowNum) -> Map.<String, Object>of(
                        "platform_key", rs.getLong("platform_key"),
                        "platform_id", rs.getString("platform_id"),
                        "platform_code", rs.getString("platform_code"),
                        "platform_name", rs.getString("platform_name")),
                platformId);
        if (source.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "플랫폼을 찾을 수 없습니다.");
        long platformKey = ((Number) source.get(0).get("platform_key")).longValue();
        String platformCode = (String) source.get(0).get("platform_code");

        var bankPlatforms = bankJdbc.query(
                "SELECT platform_id FROM bank_settlement_db.platform WHERE platform_code = ?",
                (rs, rowNum) -> rs.getLong("platform_id"), platformCode);
        if (bankPlatforms.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "은행 플랫폼 기본 정보가 아직 연결되지 않았습니다.");
        }
        long bankPlatformId = bankPlatforms.get(0);
        var sourceMerchants = platformJdbc.queryForList(
                "SELECT merchant_external_id, merchant_code, seller_name FROM platform_db.platform_seller " +
                        "WHERE platform_key = ? ORDER BY seller_id", platformKey);
        List<Map<String, Object>> merchants = new ArrayList<>();
        for (var sourceMerchant : sourceMerchants) {
            String merchantCode = (String) sourceMerchant.get("merchant_code");
            var bankMerchants = bankJdbc.queryForList(
                    "SELECT merchant_id, status FROM bank_settlement_db.merchant " +
                            "WHERE platform_id = ? AND merchant_code = ?",
                    bankPlatformId, merchantCode);
            Long merchantId = bankMerchants.isEmpty() ? null
                    : ((Number) bankMerchants.get(0).get("merchant_id")).longValue();
            String merchantStatus = bankMerchants.isEmpty() ? null
                    : (String) bankMerchants.get(0).get("status");
            var contractRows = merchantId == null
                    ? bankJdbc.queryForList(
                            "SELECT contract_id, contract_version, status, fee_bps, merchant_id " +
                                    "FROM bank_settlement_db.platform_merchant_contract " +
                                    "WHERE platform_id = ? AND merchant_id IS NULL ORDER BY contract_id",
                            bankPlatformId)
                    : bankJdbc.queryForList(
                            "SELECT contract_id, contract_version, status, fee_bps, merchant_id " +
                                    "FROM bank_settlement_db.platform_merchant_contract " +
                                    "WHERE platform_id = ? AND (merchant_id = ? OR merchant_id IS NULL) " +
                                    "ORDER BY merchant_id, contract_id",
                            bankPlatformId, merchantId);
            List<Map<String, Object>> contracts = contractRows.stream().map(row -> {
                Map<String, Object> contract = new LinkedHashMap<>();
                contract.put("contract_id", row.get("contract_id"));
                contract.put("contract_version", row.get("contract_version"));
                contract.put("status", row.get("status"));
                contract.put("fee_bps", row.get("fee_bps"));
                contract.put("scope", row.get("merchant_id") == null ? "PLATFORM" : "MERCHANT");
                return contract;
            }).toList();
            Map<String, Object> merchant = new LinkedHashMap<>();
            merchant.put("merchant_external_id", sourceMerchant.get("merchant_external_id"));
            merchant.put("merchant_code", merchantCode);
            merchant.put("merchant_name", sourceMerchant.get("seller_name"));
            merchant.put("merchant_id", merchantId);
            merchant.put("merchant_status", merchantStatus);
            merchant.put("contracts", contracts);
            merchants.add(merchant);
        }
        Map<String, Object> response = new LinkedHashMap<>(source.get(0));
        response.put("bank_platform_id", bankPlatformId);
        response.put("merchants", List.copyOf(merchants));
        return response;
    }
}
