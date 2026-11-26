/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 업종별 법령의 원문과 검증 정보를 매핑합니다.
 */
package com.woori.wooriduri.regist.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Entity
@Table(name = "law")
@Getter
@Setter
@NoArgsConstructor
public class Law {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "law_id")
    private Long lawId;

    @Column(name = "category", nullable = false, length = 32)
    private String category;

    @Column(name = "law_type", nullable = false, length = 32)
    private String lawType;

    @Column(name = "law_name", nullable = false, length = 255)
    private String lawName;

    @Column(name = "provision", nullable = false, length = 255)
    private String provision;

    @Column(name = "version_label", nullable = false, length = 128)
    private String versionLabel;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "source_text", nullable = false,
            columnDefinition = "LONGTEXT")
    private String sourceText;

    @Column(name = "source_url", nullable = false, length = 2048)
    private String sourceUrl;

    @Column(name = "verified_at")
    private LocalDate verifiedAt;
}
