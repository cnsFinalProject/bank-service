package com.br.bank.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.br.bank.config.SeedProperties;
import com.br.bank.repository.AccountRepository;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

// 이름 설정 검사와 프로필별 빈 등록을 DB 없이 본다
// 시드는 ApplicationRunner라 여기서 예외가 나면 Spring이 시작을 멈춘다
class SeedServiceTests {

	final JdbcTemplate jdbc = mock(JdbcTemplate.class);
	final AccountRepository accounts = mock(AccountRepository.class);

	SeedService service(List<String> names) {
		return new SeedService(jdbc, accounts, new SeedProperties(names), "901");
	}

	@Test
	@DisplayName("표가 비어 있는데 이름이 비면 빠진 환경 변수 이름만 알리고 멈추며 아무것도 넣지 않는다")
	void 이름이_비면_시작_실패() {
		when(accounts.count()).thenReturn(0L);
		SeedService service = service(Arrays.asList("테스트일", "테스트이", "", "테스트사", "테스트오", " ", "테스트칠", null));

		assertThatThrownBy(() -> service.run(null))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageEndingWith("비어 있는 환경 변수: SEED_NAME_03, SEED_NAME_06, SEED_NAME_08")
				.hasMessageNotContaining("테스트");
		verifyNoInteractions(jdbc);
	}

	@Test
	@DisplayName("이름 목록이 없거나 8개보다 적으면 모자란 번호를 빠진 이름으로 알린다")
	void 이름이_모자라면_실패() {
		when(accounts.count()).thenReturn(0L);

		assertThatThrownBy(() -> service(null).run(null)).hasMessageContaining("SEED_NAME_01");
		assertThatThrownBy(() -> service(List.of("테스트일")).run(null))
				.hasMessageContaining("SEED_NAME_02")
				.hasMessageContaining("SEED_NAME_08")
				.hasMessageNotContaining("SEED_NAME_01");
		verifyNoInteractions(jdbc);
	}

	@Test
	@DisplayName("이름 앞뒤에 공백 · 줄바꿈이 섞여도 떼고 예금주로 저장한다")
	void 이름_앞뒤_공백은_떼고_저장() {
		when(accounts.count()).thenReturn(0L);
		List<String> names = SeedServiceIntegrationTests.NAMES.stream().map(name -> " " + name + " \n").toList();

		service(names).run(null);

		for (int n = 1; n <= 8; n++) {
			verify(jdbc).update(contains("tb_bacnt_m"), eq(SeedService.accountNum("901", n)), any(), any(),
					eq(SeedServiceIntegrationTests.NAMES.get(n - 1)), any(), any());
		}
	}

	@Test
	@DisplayName("이미 시드가 있으면 이름이 비어 있어도 멈추지 않고 건너뛴다")
	void 이미_있으면_건너뜀() {
		when(accounts.count()).thenReturn(10L);

		service(List.of()).run(null);

		verifyNoInteractions(jdbc);
	}

	@Test
	@DisplayName("설정 객체를 문자열로 찍어도 이름은 안 나오고 개수만 나온다")
	void 설정을_찍어도_이름은_숨김() {
		assertThat(new SeedProperties(SeedServiceIntegrationTests.NAMES).toString())
				.contains("8개(값 숨김)")
				.doesNotContain(SeedServiceIntegrationTests.NAMES);
		assertThat(new SeedProperties(null).toString()).contains("0개(값 숨김)");
	}

	// @Profile만 보므로 DB 대신 가짜 빈을 넣고 컨텍스트를 띄운다
	final ApplicationContextRunner contexts = new ApplicationContextRunner()
			.withPropertyValues("bank.code=901")
			.withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
			.withBean(AccountRepository.class, () -> mock(AccountRepository.class))
			.withUserConfiguration(SeedService.class);

	@Test
	@DisplayName("local · dev 프로필로 켜면 시드 빈이 생긴다")
	void local_dev이면_시드_빈() {
		for (String profile : List.of("local", "dev")) {
			contexts.withPropertyValues("spring.profiles.active=" + profile)
					.run(context -> assertThat(context).as(profile).hasSingleBean(SeedService.class));
		}
	}

	@Test
	@DisplayName("프로필이 없거나 local · dev가 아니면(prod 등) 시드 빈이 없다")
	void 다른_프로필이면_시드_빈_없음() {
		contexts.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SeedService.class));
		contexts.withPropertyValues("spring.profiles.active=prod,bank-a")
				.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SeedService.class));
	}

}
