/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 템플릿에서 사용하는 업종 정보를 매핑합니다.
 */
package com.woori.wooriduri.regist.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "industry")
@Getter
@Setter
@NoArgsConstructor
public class Industry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "industry_id")
    private Long industryId;

    @Column(name = "industry_code",
            nullable = false,
            unique = true,
            length = 32)
    private String industryCode;

    @Column(name = "industry_name",
            nullable = false,
            length = 100)
    private String industryName;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;
}
