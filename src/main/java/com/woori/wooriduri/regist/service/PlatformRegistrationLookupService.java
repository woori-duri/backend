/** 담당자: 최윤하 | 날짜: 2026-12-09 | 기능: 템플릿 심사 상태와 관계없이 은행 플랫폼의 이름을 조회합니다. */
/**
 * 담당자: 김수아
 * 날짜: 2026-12-02
 * 기능: 플랫폼 템플릿 심사·수정·삭제와 은행 측 입점사·계약 조회를 처리합니다.
 */
/**
 * 담당자: 최종관
 * 날짜: 2026-12-06
 * 기능: 은행 DB에 없는 새 플랫폼도 등록 요청할 수 있도록, 플랫폼 코드 없이 오면 업종별 다음 코드를 정하고 같은 이름의 기존 플랫폼과 겹치지 않게 확인합니다.
 */
package com.woori.wooriduri.regist.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import java.sql.Statement;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PlatformRegistrationLookupService {
    private final JdbcTemplate platformJdbc;
    private final JdbcTemplate bankJdbc;
    private final ObjectMapper mapper;

    public List<Map<String, Object>> findSubmittedTemplates() {
        return bankJdbc.queryForList("SELECT t.platform_template_id, t.platform_id, t.industry_template_id, " +
                "t.version, t.status, t.override_fields, t.final_fields, t.hold_policy, " +
                "t.approved_by, t.approved_at, t.rejection_reason, t.created_at, " +
                "p.platform_code, p.platform_name, p.industry_id, i.industry_name, b.version AS industry_version, " +
                "(SELECT COUNT(*) FROM bank_settlement_db.merchant m WHERE m.platform_id = p.platform_id) AS merchant_count " +
                "FROM bank_settlement_db.platform_template t " +
                "JOIN bank_settlement_db.platform p ON p.platform_id = t.platform_id " +
                "JOIN bank_settlement_db.industry i ON i.industry_id = p.industry_id " +
                "JOIN bank_settlement_db.industry_template b ON b.template_id = t.industry_template_id " +
                // 담당자: 최종관 / 날짜: 2026-12-05 / 기능: 삭제(DELETED)된 플랫폼 템플릿은 목록에서 뺍니다.
                "WHERE t.status NOT IN ('DRAFT', 'DELETED') " +
                "ORDER BY t.platform_template_id DESC");
    }

    public PlatformRegistrationLookupService(
            @Qualifier("platformJdbcTemplate") JdbcTemplate platformJdbc,
            @Qualifier("bankJdbcTemplate") JdbcTemplate bankJdbc, ObjectMapper mapper) {
        this.platformJdbc = platformJdbc;
        this.bankJdbc = bankJdbc;
        this.mapper = mapper;
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: 플랫폼 코드가 비어 있으면 새 플랫폼으로 보고 업종 코드 기준 다음 코드를 정해 은행 DB에 만든 뒤 플랫폼 템플릿을 검토 요청합니다.
     */
    @Transactional
    public Map<String, Object> submitTemplate(Map<String, Object> draft) {
        try {
            long industryTemplateId = ((Number) draft.get("industry_template_id")).longValue();
            var industry = bankJdbc.queryForMap("SELECT industry_id FROM bank_settlement_db.industry_template WHERE template_id = ? AND status = 'APPROVED'", industryTemplateId);
            long industryId = ((Number) industry.get("industry_id")).longValue();
            String name = String.valueOf(draft.get("platform_name")).trim();
            if (name.isEmpty() || name.length() > 100) throw new IllegalArgumentException("플랫폼명을 확인해 주세요.");
            Object rawCode = draft.get("platform_code");
            String code;
            if (rawCode == null || String.valueOf(rawCode).isBlank()) {
                // 새 플랫폼: 이름이 같은 은행 플랫폼이 이미 있으면 새로 만들지 않는다.
                Integer sameName = bankJdbc.queryForObject(
                        "SELECT COUNT(*) FROM bank_settlement_db.platform WHERE platform_name = ?", Integer.class, name);
                if (sameName != null && sameName > 0)
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "같은 이름의 플랫폼이 이미 은행에 등록되어 있습니다.");
                String industryCode = bankJdbc.queryForObject(
                        "SELECT industry_code FROM bank_settlement_db.industry WHERE industry_id = ?", String.class, industryId);
                List<String> codes = bankJdbc.queryForList(
                        "SELECT platform_code FROM bank_settlement_db.platform WHERE platform_code LIKE ?",
                        String.class, "PLT-" + industryCode + "-%");
                code = nextPlatformCode(industryCode, codes);
            } else {
                code = String.valueOf(rawCode).trim();
            }
            var existing = bankJdbc.queryForList("SELECT platform_id FROM bank_settlement_db.platform WHERE platform_code = ?", code);
            long platformId;
            if (existing.isEmpty()) {
                KeyHolder key = new GeneratedKeyHolder();
                bankJdbc.update(connection -> {
                    var statement = connection.prepareStatement("INSERT INTO bank_settlement_db.platform (platform_code, platform_name, industry_id, status, created_at) VALUES (?, ?, ?, 'DRAFT', CURRENT_TIMESTAMP(3))", Statement.RETURN_GENERATED_KEYS);
                    statement.setString(1, code); statement.setString(2, name); statement.setLong(3, industryId); return statement;
                }, key);
                platformId = key.getKey().longValue();
            } else platformId = ((Number) existing.get(0).get("platform_id")).longValue();
            String version = String.valueOf(draft.get("version"));
            KeyHolder templateKey = new GeneratedKeyHolder();
            bankJdbc.update(connection -> {
                var statement = connection.prepareStatement("INSERT INTO bank_settlement_db.platform_template (platform_id, industry_template_id, version, status, override_fields, final_fields, hold_policy, created_at) VALUES (?, ?, ?, 'IN_REVIEW', ?, ?, ?, CURRENT_TIMESTAMP(3))", Statement.RETURN_GENERATED_KEYS);
                statement.setLong(1, platformId); statement.setLong(2, industryTemplateId); statement.setString(3, version);
                statement.setString(4, mapper.writeValueAsString(draft.get("override_fields")));
                statement.setString(5, mapper.writeValueAsString(draft.get("final_fields")));
                statement.setString(6, mapper.writeValueAsString(draft.get("hold_policy"))); return statement;
            }, templateKey);
            return Map.of("platform_id", platformId, "platform_code", code,
                    "platform_template_id", templateKey.getKey().longValue(), "status", "IN_REVIEW");
        } catch (ResponseStatusException e) {
            throw e;
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 등록된 플랫폼 템플릿 버전입니다.", e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "플랫폼 템플릿 저장값을 확인해 주세요.", e);
        }
    }

    /**
     * 담당자: 최종관
     * 날짜: 2026-12-06
     * 기능: PLT-업종-세 자리 번호 형식의 기존 코드 중 가장 큰 번호 다음 코드를 만듭니다(예: PLT-AIR-005 다음은 PLT-AIR-006).
     */
    static String nextPlatformCode(String industryCode, List<String> existingCodes) {
        String prefix = "PLT-" + industryCode + "-";
        int max = 0;
        for (String existing : existingCodes) {
            if (existing == null || !existing.startsWith(prefix)) continue;
            String number = existing.substring(prefix.length());
            if (number.matches("\\d{1,6}")) max = Math.max(max, Integer.parseInt(number));
        }
        return prefix + String.format("%03d", max + 1);
    }

    public Map<String, Object> decideTemplate(long id, Map<String, Object> decision) {
        String status = String.valueOf(decision.get("status"));
        if (!status.equals("APPROVED") && !status.equals("REJECTED")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "승인 상태를 확인해 주세요.");
        String reason = status.equals("REJECTED") ? String.valueOf(decision.get("reason")).trim() : null;
        if (status.equals("REJECTED") && (reason.isEmpty() || reason.equals("null"))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "반려 사유를 입력해 주세요.");
        int count = bankJdbc.update("UPDATE bank_settlement_db.platform_template SET status = ?, approved_by = ?, approved_at = ?, rejection_reason = ? WHERE platform_template_id = ? AND status = 'IN_REVIEW'", status,
                status.equals("APPROVED") ? ((Number) decision.get("reviewer_id")).longValue() : null,
                status.equals("APPROVED") ? java.time.LocalDateTime.now() : null, reason, id);
        if (count == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "검토 중인 플랫폼 템플릿을 찾을 수 없습니다.");
        return Map.of("platform_template_id", id, "status", status);
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-02
     * 기능: 승인담당자가 승인된 플랫폼 템플릿의 정책을 DB에 수정합니다.
     */
    @Transactional
    public Map<String, Object> updateApprovedTemplate(long id, Map<String, Object> body) {
        Object reviewer = body.get("reviewer_id");
        if (!(reviewer instanceof Number reviewerId) || reviewerId.longValue() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "담당자를 확인해 주세요.");
        }
        if (body.get("override_fields") == null || body.get("final_fields") == null
                || body.get("hold_policy") == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "플랫폼 템플릿 수정값을 확인해 주세요.");
        }
        try {
            String overrides = mapper.writeValueAsString(body.get("override_fields"));
            String finalFields = mapper.writeValueAsString(body.get("final_fields"));
            String holdPolicy = mapper.writeValueAsString(body.get("hold_policy"));
            int count = bankJdbc.update(
                    "UPDATE bank_settlement_db.platform_template " +
                            "SET override_fields = ?, final_fields = ?, hold_policy = ?, approved_by = ?, approved_at = CURRENT_TIMESTAMP(3) " +
                            "WHERE platform_template_id = ? AND status = 'APPROVED'",
                    overrides, finalFields, holdPolicy, reviewerId.longValue(), id);
            if (count == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "승인된 플랫폼 템플릿을 찾을 수 없습니다.");
            }
            return Map.of("platform_template_id", id, "status", "APPROVED");
        } catch (ResponseStatusException cause) {
            throw cause;
        } catch (Exception cause) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "플랫폼 템플릿 수정값을 확인해 주세요.", cause);
        }
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-02
     * 기능: 승인담당자가 승인된 플랫폼 템플릿을 DB에서 삭제하고 연결 계약을 보존합니다.
     */
    /**
     * 담당자: 최종관
     * 날짜: 2026-12-05
     * 기능: 행을 지우지 않고 DELETED 상태로 바꿔 기록을 남기고, 연결 계약은 기존처럼 템플릿 연결만 풉니다.
     */
    @Transactional
    public void deleteApprovedTemplate(long id, Map<String, Object> body) {
        Object reviewer = body.get("reviewer_id");
        if (!(reviewer instanceof Number reviewerId) || reviewerId.longValue() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "담당자를 확인해 주세요.");
        }
        var templates = bankJdbc.queryForList(
                "SELECT platform_id FROM bank_settlement_db.platform_template " +
                        "WHERE platform_template_id = ? AND status = 'APPROVED' FOR UPDATE",
                id);
        if (templates.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "승인된 플랫폼 템플릿을 찾을 수 없습니다.");
        }
        long platformId = ((Number) templates.get(0).get("platform_id")).longValue();
        bankJdbc.update(
                "UPDATE bank_settlement_db.platform_merchant_contract " +
                        "SET platform_template_id = NULL " +
                        "WHERE platform_id = ? AND platform_template_id = ?",
                platformId, id);
        int count = bankJdbc.update(
                "UPDATE bank_settlement_db.platform_template SET status = 'DELETED' " +
                        "WHERE platform_template_id = ? AND status = 'APPROVED'",
                id);
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "승인된 플랫폼 템플릿을 찾을 수 없습니다.");
        }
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
    public Map<String, Object> findMerchants(long platformId) {
        var platforms = bankJdbc.queryForList(
                "SELECT platform_id, platform_name FROM bank_settlement_db.platform WHERE platform_id = ?", platformId);
        if (platforms.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "플랫폼을 찾을 수 없습니다.");
        List<Map<String, Object>> settlementAccounts = bankJdbc.query(
                        "SELECT s.account_id, s.owner_type, s.bank_code, s.bank_name, s.account_holder, " +
                        "s.is_verified, s.status, s.platform_id, s.merchant_id " +
                        "FROM bank_settlement_db.settlement_account s " +
                        "WHERE s.platform_id = ? OR s.merchant_id IN " +
                        "(SELECT m.merchant_id FROM bank_settlement_db.merchant m WHERE m.platform_id = ?) " +
                        "ORDER BY s.owner_type, s.merchant_id, s.account_id",
                (rs, rowNum) -> {
                    Map<String, Object> account = new LinkedHashMap<>();
                    account.put("account_id", rs.getLong("account_id"));
                    account.put("owner_type", rs.getString("owner_type"));
                    account.put("bank_code", rs.getString("bank_code"));
                    account.put("bank_name", rs.getString("bank_name"));
                    account.put("account_number", "암호화 계좌번호");
                    account.put("account_holder", rs.getString("account_holder"));
                    account.put("is_verified", rs.getBoolean("is_verified"));
                    account.put("status", rs.getString("status"));
                    account.put("platform_id", rs.getObject("platform_id"));
                    account.put("merchant_id", rs.getObject("merchant_id"));
                    return account;
                }, platformId, platformId);
        var sourceMerchants = bankJdbc.queryForList(
                "SELECT merchant_id, external_merchant_id, merchant_code, merchant_name, status " +
                        "FROM bank_settlement_db.merchant WHERE platform_id = ? ORDER BY merchant_id", platformId);
        var contractRows = bankJdbc.queryForList(
                "SELECT * FROM bank_settlement_db.platform_merchant_contract WHERE platform_id = ? ORDER BY contract_id", platformId);
        List<Map<String, Object>> merchants = new ArrayList<>();
        for (var sourceMerchant : sourceMerchants) {
            Long merchantId = ((Number) sourceMerchant.get("merchant_id")).longValue();
            Map<String, Object> merchant = new LinkedHashMap<>(sourceMerchant);
            merchant.put("contracts", contractRows.stream()
                    .filter(row -> merchantId.equals(row.get("merchant_id")))
                    .map(row -> new LinkedHashMap<>(row)).toList());
            merchants.add(merchant);
        }
        Map<String, Object> response = new LinkedHashMap<>(platforms.get(0));
        response.put("common_contracts", contractRows.stream()
                .filter(row -> row.get("merchant_id") == null)
                .map(row -> new LinkedHashMap<>(row)).toList());
        response.put("merchants", List.copyOf(merchants));
        response.put("settlement_account", List.copyOf(settlementAccounts));
        return response;
    }

    public Map<String, Object> findMerchantsByName(String name) {
        if (name == null || name.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "플랫폼명을 확인해 주세요.");
        var platforms = bankJdbc.queryForList(
                "SELECT platform_id, platform_code, " +
                        "(SELECT COUNT(*) FROM bank_settlement_db.merchant m WHERE m.platform_id = p.platform_id) AS merchant_count " +
                        "FROM bank_settlement_db.platform p WHERE p.platform_name = ? " +
                        "ORDER BY (p.platform_code LIKE 'PL-MOCK-%') ASC, merchant_count DESC, p.platform_id ASC LIMIT 2", name.trim());
        if (platforms.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "은행 DB에 등록된 플랫폼을 찾을 수 없습니다.");
        if (platforms.size() > 1
                && !String.valueOf(platforms.get(0).get("platform_code")).startsWith("PL-MOCK-")
                && !String.valueOf(platforms.get(1).get("platform_code")).startsWith("PL-MOCK-")
                && ((Number) platforms.get(0).get("merchant_count")).longValue()
                    == ((Number) platforms.get(1).get("merchant_count")).longValue()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "동일한 이름의 실제 플랫폼이 여러 개이므로 플랫폼 코드를 선택해야 합니다.");
        }
        return findMerchants(((Number) platforms.get(0).get("platform_id")).longValue());
    }

    /**
     * 담당자: 김수아
     * 날짜: 2026-12-02
     * 기능: 은행 입점사 관리 화면에 실제 merchant 테이블의 전체 입점사와 계좌 확인 상태를 제공합니다.
     */
    public List<Map<String, Object>> findAllMerchants() {
        return bankJdbc.query(
                "SELECT m.merchant_id, m.platform_id, p.platform_name, m.merchant_name, m.merchant_code, " +
                        "m.external_merchant_id, m.status, m.settlement_account_id, " +
                        "COALESCE(a.is_verified, 0) AS account_is_verified " +
                        "FROM bank_settlement_db.merchant m " +
                        "JOIN bank_settlement_db.platform p ON p.platform_id = m.platform_id " +
                        "LEFT JOIN bank_settlement_db.settlement_account a " +
                "ON a.account_id = m.settlement_account_id " +
                "WHERE EXISTS (SELECT 1 FROM bank_settlement_db.platform_template t " +
                "WHERE t.platform_id = m.platform_id AND t.status = 'APPROVED') " +
                        "ORDER BY p.platform_name, m.merchant_name, m.merchant_id",
                (rs, rowNum) -> {
                    Map<String, Object> merchant = new LinkedHashMap<>();
                    merchant.put("merchant_id", rs.getLong("merchant_id"));
                    merchant.put("platform_id", rs.getLong("platform_id"));
                    merchant.put("platform_name", rs.getString("platform_name"));
                    merchant.put("merchant_name", rs.getString("merchant_name"));
                    merchant.put("merchant_code", rs.getString("merchant_code"));
                    merchant.put("external_merchant_id", rs.getString("external_merchant_id"));
                    merchant.put("status", rs.getString("status"));
                    merchant.put("settlement_account_id", rs.getObject("settlement_account_id"));
                    merchant.put("account_is_verified", rs.getBoolean("account_is_verified"));
                    return merchant;
                });
    }

    public List<Map<String, Object>> findBankPlatforms(String name) {
        if (name == null || name.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "플랫폼명을 확인해 주세요.");
        return bankJdbc.queryForList(
                "SELECT platform_id, platform_code, platform_name, industry_id FROM bank_settlement_db.platform " +
                        "WHERE platform_name = ? ORDER BY platform_id", name.trim());
    }

    public List<Map<String, Object>> findBankPlatformNames() {
        return bankJdbc.queryForList(
                "SELECT platform_id, platform_code, platform_name FROM bank_settlement_db.platform ORDER BY platform_id");
    }
}
