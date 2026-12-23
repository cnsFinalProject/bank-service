# bank-service API 명세 준비

**기능 명세서 작성 전 초안 · GitHub 저장소 생성 단계**

## 명세 대상

모의 계좌·잔액 확인, 이체·원장 반영과 결과 조회를 검토한다. 메서드·경로·입출력·오류 코드와 접근 권한은 기능 명세에서 확정한다.

## 작성 기준

OpenAPI를 API 계약으로 사용한다. 호출 방향, 필요한 요청·응답 예시, 오류 처리와 관련 요구사항 ID를 정리한다. 세부 흐름은 [서비스 경계](../architecture/overview.md)를 참고한다.

## 조회 API (가안 · WBS 3.6.2)

모의 오픈뱅킹(open-banking-service)만 부른다. 모든 요청에 `X-API-Key` 헤더가 필요하고, 없거나 틀리면 본문 없이 401이다. 아래 예시는 모두 가짜 값이다.

| 메서드 · 경로 | 하는 일 |
| --- | --- |
| `GET /accounts/{no}` | 계좌번호로 예금주와 상태를 조회한다 |
| `GET /clients/{id}/accounts` | 은행 고객 ID로 그 고객의 계좌 목록을 조회한다 |
| `GET /accounts/{no}/balance` | 계좌번호로 잔액을 조회한다 |

`GET /accounts/901-000-000001` → 200

```json
{"accountNo": "901-000-000001", "holderName": "테스트", "status": "ACTIVE"}
```

`GET /clients/TESTCUST/accounts` → 200. 계좌가 없는 고객이면 `{"items": []}`

```json
{"items": [{"accountNo": "901-000-000001", "holderName": "테스트", "status": "ACTIVE"}]}
```

`GET /accounts/901-000-000001/balance` → 200. 금액은 원 단위 정수다. 보류 금액이 없어 `availableBalance`는 `balance`와 같다

```json
{"accountNo": "901-000-000001", "balance": 1000, "availableBalance": 1000}
```

- `status`는 `ACTIVE`(정상) · `SUSPENDED`(정지) · `CLOSED`(해지)다. 정지 · 해지 계좌도 200으로 조회된다.
- **404**: 없는 계좌번호와 은행 내부 계정 번호는 똑같이 본문 없는 404다. 내부 계정이 있는지 드러내지 않는다. 404 본문 모양은 아직 정하지 않았다(결정 필요).
