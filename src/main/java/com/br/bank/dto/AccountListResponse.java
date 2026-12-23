package com.br.bank.dto;

import java.util.List;

public record AccountListResponse(List<AccountResponse> items) {
}
