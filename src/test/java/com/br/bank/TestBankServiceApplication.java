package com.br.bank;

import org.springframework.boot.SpringApplication;

public class TestBankServiceApplication {

	public static void main(String[] args) {
		SpringApplication.from(BankServiceApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
