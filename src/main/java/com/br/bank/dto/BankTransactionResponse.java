package com.br.bank.dto;

// 업무 결과. bankRspCode: 000 성공 · 404 · 410 · 423 · 422 거절 · 409 같은 번호인데 내용이 다름 · 400 저장한 것 없음 · 813 결과 확정(settle)이 닫은 번호
// 400 = 같은 번호가 아직 처리 중이거나, 계좌 잠금을 1초 안에 얻지 못해 아무것도 저장하지 않음. 같은 bankTranId로 다시 보내면 됨
public record BankTransactionResponse(String bankTranId, String bankRspCode) {
}
