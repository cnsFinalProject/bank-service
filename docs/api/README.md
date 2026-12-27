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

## 출금 API (가안 · WBS 3.6.3)

모의 오픈뱅킹(open-banking-service)만 부르고 `X-API-Key`가 필요하다. 고객 계좌에서 미결제 계정으로 돈을 옮긴다. 칸 이름은 아직 정하지 않았다(결정 필요). 아래 예시는 모두 가짜 값이다.

`POST /accounts/901-000-000001/transactions?command=withdrawal`

```json
{"bankTranId": "M202612345U000000001", "amount": 300000, "customerPrintContent": "바로바로 테스트", "unsettledPrintContent": "T7"}
```

- `bankTranId`: 금결원 은행거래고유번호 20자(이용기관코드 10자 + `U` + 9자, 영문 대문자 · 숫자). `amount`: 원 단위 정수, 1 이상. 적요 2개: 고객 줄 · 미결제 줄에 각각 찍히는 글, 필수, 20자까지

→ 200

```json
{"bankTranId": "M202612345U000000001", "bankRspCode": "000"}
```

업무 결과는 거절까지 모두 HTTP 200이고 `bankRspCode`로 나눈다.

| `bankRspCode` | 뜻 | 저장 |
| --- | --- | --- |
| `000` | 성공. 잔액 · 원장 2줄(합 0) 반영 | 함 |
| `404` · `410` · `423` · `422` | 없는 계좌 · 해지 · 정지 · 잔액 부족(내부 계정 번호도 422). 이 순서로 가린다. 돈은 그대로 | 함 |
| `409` | 같은 `bankTranId`인데 계좌나 금액이 다름. 첫 결과는 그대로 | 안 함 |
| `400` | 같은 번호가 아직 처리 중이거나, 계좌 잠금을 1초 안에 얻지 못해 아무것도 저장하지 않음. 같은 `bankTranId`로 다시 보내면 됨. 거절이 아니다 | 안 함 |

- 같은 `bankTranId`로 같은 내용을 다시 보내면 돈을 움직이지 않고 첫 결과(거절 포함)를 그대로 준다. 적요만 다른 것은 같은 내용으로 본다.
- HTTP 오류는 요청 자체가 잘못됐을 때만 준다: 본문 · 거래번호 형식 · 금액 · `command`가 틀리면 400, 키가 없거나 틀리면 401. 본문 `bankRspCode` 400(처리 중 · 잠금 대기 초과)과 HTTP 400은 다르다.

## 입금 API (가안 · WBS 3.6.4)

미결제 계정에서 고객 계좌로 돈을 옮긴다. 입금과 반환이 함께 쓰고, 은행은 둘을 구분하지 않는다. 요청 · 응답 · 형식 검사 · 재요청 · 잠금 대기는 [출금 API](#출금-api-가안--wbs-363)와 같고 아래만 다르다.

`POST /accounts/902-000-000001/transactions?command=deposit`

```json
{"bankTranId": "M202612345U000000002", "amount": 300000, "customerPrintContent": "바로바로 테스트", "unsettledPrintContent": "T7"}
```

- `422`는 내부 계정 번호일 때만 나온다. 미결제 잔액이 모자라도 거절하지 않고 미결제가 마이너스가 된다(출금 은행과 입금 은행이 다르면 두 은행의 미결제 합이 0이다).
- 거래 종류도 요청 내용에 들어간다. 출금에 쓴 `bankTranId`로 입금을 보내거나 그 반대면 `409`다.
