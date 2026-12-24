package com.br.bank.dto;

// 업무 결과. bankRspCode: 000 성공 · 404 · 410 · 423 · 422 거절 · 409 같은 번호인데 내용이 다름 · 400 처리 중
public record BankTransactionResponse(String bankTranId, String bankRspCode) {
}
