/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 업종별 등록 템플릿과 승인 상태를 매핑합니다.
 */
package com.woori.wooriduri.regist.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

@Entity
@Table(name = "industry_template")
@Getter
@Setter
@NoArgsConstructor
public class IndustryTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "template_id")
    private Long templateId;

    @Column(name = "industry_id", nullable = false)
    private Long industryId;

    @Column(name = "version", nullable = false, length = 64)
    private String version;

    @Column(name = "status", nullable = false, length = 20)
    private String status = "DRAFT";

    @Column(name = "approved_by")
    private Long approvedBy;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recipients", nullable = false,
            columnDefinition = "JSON")
    private String recipients;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "fee_policy", nullable = false,
            columnDefinition = "JSON")
    private String feePolicy;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "confirm_rule", nullable = false,
            columnDefinition = "JSON")
    private String confirmRule;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "settlement_cycle", nullable = false,
            columnDefinition = "JSON")
    private String settlementCycle;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "refund_policy", nullable = false,
            columnDefinition = "JSON")
    private String refundPolicy;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "custom_fields", nullable = false,
            columnDefinition = "JSON")
    private String customFields;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "law_refs", nullable = false,
            columnDefinition = "JSON")
    private String lawRefs;
}
