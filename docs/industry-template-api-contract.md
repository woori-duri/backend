# 업종 정산 템플릿 생성 API 계약

코드 기준: `IndustryTemplateController`, `IndustryTemplateService`, `AiTemplateResponse`, `template-schema.json`, `PromptBuilder`, `AiResponseValidator`.

## 요청과 실제 응답 외곽

`POST /api/v1/industry-templates/generate`는 HTTP 201을 반환한다. 요청은 `{ "industry_name": "숙박", "description": "..." }`이며 `industry_name`은 필수 1~100자, `description`은 선택 4000자 이하다. 별칭 `industryName`도 요청에 허용된다. 지원 업종은 항공(AIR), 의약품(PHM), 숙박(ACC), 문화·공연(PRF), 여행(TRV), 배달(DLV)이다.

응답의 공통 외곽 필드는 `template_id`, `industry_id`, `version`, `status`, `approved_by`, `approved_at`, `rejection_reason`, 템플릿 일곱 항목, `industry`, `laws`, `needs_review`다. 저장 상태는 `DRAFT`, 버전은 업종 코드 기반 순차 식별자(예: `PHM-PAYMENT-V1`, `PHM-PAYMENT-V2`), 승인/반려 필드는 생성 직후 null, `needs_review`는 true다.

```json
{
  "template_id": 123,
  "industry_id": 3,
  "version": "PHM-PAYMENT-V1",
  "status": "DRAFT",
  "approved_by": null,
  "approved_at": null,
  "rejection_reason": null,
  "recipients": {},
  "fee_policy": {},
  "confirm_rule": {},
  "settlement_cycle": {},
  "refund_policy": {},
  "custom_fields": [],
  "law_refs": [],
  "industry": {"industry_id": 3, "industry_code": "ACC", "industry_name": "숙박", "is_active": true},
  "laws": [],
  "needs_review": true
}
```

위 외곽 예시는 코드에 있는 응답 필드/타입을 설명하는 템플릿이다. placeholder ID/UUID 및 빈 객체는 실제 생성 레코드가 아니다.

## 템플릿 공통 스키마

LLM 출력 최상위 필수 키는 `recipients`, `fee_policy`, `confirm_rule`, `settlement_cycle`, `refund_policy`, `custom_fields`, `law_refs`다. 객체는 schema에서 허용한 키만 가질 수 있다. `AiTemplateResponse`는 내부 JSON 일곱 필드를 `JsonNode`로 전달한다. 이는 전체 HTTP 응답 DTO가 아니다.

각 항목의 `basis` 필수 구조는 다음과 같다.

```json
{"origin":"UNVERIFIED","reason":"계약 정보 필요: 확인할 계약 조건","law_ids":[],"needs_review":true}
```

`origin`: `LAW_REQUIREMENT | DISPUTE_STANDARD | AI_RECOMMENDATION | UNVERIFIED`; `law_ids`는 정수 법령 ID 배열, `needs_review`는 boolean이다. 항목별 실행값과 근거를 함께 판단하며, 추천으로 계약 실행 조건을 정하지 않는다.

| 경로 | 필수 필드 / 타입 | 미확정 표현 및 제약 |
|---|---|---|
| `recipients` | `options:string[]`, `selected:string[]`, `basis`; `option_details`는 선택적 배열 (`code`, `label`, `execution_owner_type`) | generation의 유연 검증 경로는 옵션을 `PLATFORM`,`MERCHANT`로 정규화하고 선택은 빈 배열로 둔다. 후보 설명은 AI 추천이며 법령 인용 없음. |
| `fee_policy` | `rate`, `min`, `max`: number 또는 null; `basis` | 미확정이면 셋 모두 null이어야 하고 `UNVERIFIED`, review true. 값이 있으면 0~100, min ≤ rate ≤ max 및 법령/분쟁 근거가 필요. |
| `confirm_rule` | `source`, `event`, `basis` | source/event 모두 null이면 미확정. source는 `PLATFORM` 또는 `PG`; PG event는 `PAYMENT_APPROVED`, 플랫폼 event는 업종별 허용 목록. 거래 확정은 선택한 이벤트 발생 시점에 적용한다. |
| `settlement_cycle` | `payout_days`, `day_type`, `basis` | 함께 null 또는 함께 확정. `day_type`: `BUSINESS_DAY` 또는 `CALENDAR_DAY`; 일수는 0 이상, 설정된 최댓값 이하. |
| `refund_policy` | `refund_deadline_days`, `day_type`, `groups`, `basis` | deadline/day_type 함께 null 또는 확정. 근거 있는 개별 환불 조건 그룹은 선택적으로 존재하고 각 rule에도 basis 필수. 비어 있으면 `groups:[]`. 각 조건은 review 대상. |
| `custom_fields[]` | `key`, `name`, `format`, `required`, `value`, `basis`; `options` 선택적 | format은 `text/number/boolean/date/date_range/select`. value는 string/number/boolean/null 또는 `{start:string,end:string}`. 미입력 value는 null. 업종 법령 근거가 확인된 필드만 포함. |
| `law_refs[]` | `law_id:integer`, `provision:string`, `version_label:string`; `field_paths:string[]`는 검증기가 붙이는 응답 필드 | schema 상 field_paths optional이나 validator가 canonical 응답에서 생성한다. |

## 법령 근거 연결과 화면 표시

각 정책 `basis.law_ids`가 `laws[].law_id` 및 `law_refs[].law_id`를 참조한다. 환불은 `refund_policy.groups[].conditions[].basis.law_ids`, 사용자 정의 항목은 `custom_fields[i].basis.law_ids`를 확인한다. validator는 그 연결을 `law_refs[].field_paths`로 구체화한다. 경로 예: `recipients`, `fee_policy`, `confirm_rule`, `settlement_cycle`, `refund_policy.groups.0.conditions.0`, `custom_fields.0`.

법령 표시 데이터는 생성 응답의 `laws[]`에 있다: `law_id`, `category`, `law_type`, `law_name`, `provision`, `version_label`, `effective_from` (날짜), `source_text`, `source_url`, `verified_at` (날짜). `law_refs[]`는 ID, 조문, 판본 라벨, 연결 field path를 갖는 축약/정규 참조다. UI는 ID로 `laws`를 찾아 법령명·원문·URL·검증/시행일을 보여주고, `law_refs.field_paths` 또는 각 basis의 law_ids로 필드에 근거 배지를 연결할 수 있다.

## 도메인별 필드

JSON Schema에는 업종별로 서로 다른 정책 키가 정의되어 있지 않다. 여섯 업종 모두 같은 구조를 사용한다. 차이는 `industry.industry_id/code/name`, 근거 법령 목록 `laws`, 환불/추가 필드의 실제 내용, 그리고 `confirm_rule.event`의 업종별 허용 플랫폼 이벤트다. 이벤트 허용 목록은 `app.claude.platform-events` 설정과 `PAYMENT_APPROVED` PG 이벤트로 정해진다.

`custom_fields`가 업종별 법령상 필요한 추가 입력 항목을 표현하는 확장 지점이다. 다만 해당 업종의 실제 생성 응답만이 그 항목이 있는지 확정한다.

## 프롬프트와 구조화 출력

`PromptBuilder.INSTRUCTIONS`는 정책 필드의 법령 근거와 `basis`, 근거 불충분 시 null/빈 배열, 계약 조건 추측 금지, law_refs를 실제 인용에서만 만들 것을 지시한다. `ClaudeClient`는 이 지시문을 system에 넣고 `template-schema.json`에서 `TemplateSchema.forEvents()`로 만든 JSON Schema를 `output_config.format`의 `json_schema`로 전달한다. `template-schema.json`은 LLM 내부 JSON의 구조이지 API 전체 외곽 응답 스키마가 아니다. Claude 호출 전에 모든 object의 properties를 required로 보정하고, 동적 event enum과 null을 포함한다. 실제 사용 가능한 스키마 변환은 `TemplateSchema`와 `ClaudeClient.claudeSchema()`도 참조한다.

샘플 형태는 테스트 fixture `AiFixtures.json()`에서 볼 수 있지만 법령 ID 91과 내용은 `SYNTHETIC TEST ONLY` 가상 데이터이므로 실제 결과로 제시하지 않는다.

## 저장 초안 조회

현재 `regist/controller`에는 생성 POST만 있고 저장된 초안을 조회하는 GET API는 없다. 생성 호출 응답 안에서 저장된 초안을 바로 반환한다. DB 조회 endpoint/DTO를 프런트에 연결할 계약은 현재 구현되어 있지 않다.

## 여섯 도메인 실제 결과 파일

이 저장소의 코드/fixture만으로는 여섯 도메인의 실제 LLM 생성 payload가 없다. 테스트 JSON은 명시적으로 가상이고 운영 DB/Anthropic 설정을 실행해 생성 호출도 하지 않았으므로, 임의 샘플을 실응답이라고 포장하지 않는다. 실응답은 다음 API를 각 업종에 대해 호출해 얻어야 한다. 실제 호출은 LLM 사용 및 DB에 DRAFT 저장을 발생시키므로 이 산출물 작성에서는 실행하지 않았다.

```http
POST /api/v1/industry-templates/generate
Content-Type: application/json

{"industry_name":"숙박","description":"..."}
```

각 응답에는 운영 법령 원문(source_text), URL, 검증/시행 날짜가 함께 들어간다. 실응답 저장 시 설명(description)과 법령 source_text를 점검하고 계좌·개인·거래 식별정보가 섞이지 않았는지 제거해야 한다. 인증 정보가 응답/파일에 포함되지 않게 한다.
