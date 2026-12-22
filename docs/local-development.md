# bank-service 로컬 실행

**기능 명세서 작성 전 초안 · GitHub 저장소 초기 구성**

## 실행

실행 환경과 프로젝트 초기화가 끝나면 서비스 저장소 루트에서 실행합니다. 연동 서비스는 [서비스 경계](architecture/overview.md)에서 확인합니다.

DB 준비와 기동 명령·포트는 아래 DB (로컬) 절에 있습니다.

## DB (로컬)

같은 코드를 은행마다 하나씩 띄운다. 은행은 프로필로 고른다: `bank-a`(은행 A, 코드 901, `mockbank_a_db`) · `bank-b`(은행 B, 코드 902, `mockbank_b_db`). 은행 코드는 설정값 `bank.code`다.

표는 Flyway가 만든다. 서비스가 켜질 때 `src/main/resources/db/migration`의 파일(두 은행이 같이 쓰는 표, V1)을 그 은행 스키마에 올린다.

1. infrastructure 저장소 `local` 폴더에서 `docker compose up -d mariadb-bank`로 모의 은행 DB를 띄운다. 새로 만든 빈 DB면 그대로 다음으로 간다. 옛 DDL이 만든 표가 남아 있거나(표는 있는데 `flyway_schema_history`가 없다) DB 계정이 바뀌었을 때만 그 폴더 README의 "표가 바뀌었을 때" 절 순서로 은행 DB 볼륨을 다시 만든다.
2. 은행마다 프로필을 둘 주고 실행한다. `local`만 주면 스키마를 몰라 뜨지 않는다. 비밀번호는 팀 기본값 `local`이라 주지 않아도 된다. infrastructure `local/.env`에서 `LOCAL_DB_PASSWORD`를 바꿨을 때만 같은 값을 환경 변수로 준다. 은행 프로필은 한 실행에 하나만 준다(둘을 주면 뒤의 것이 이긴다). 기본 포트 8080은 gateway가 쓰므로 두 은행 모두 포트를 따로 준다.
   - 은행 A: Active profiles `local,bank-a`, Environment variables `SERVER_PORT=<포트>;MOCK_BANK_API_KEY=<키>`
   - 은행 B: Active profiles `local,bank-b`, Environment variables `SERVER_PORT=<다른 포트>;MOCK_BANK_API_KEY=<키>`
   - 명령줄(PowerShell): `$env:MOCK_BANK_API_KEY='<키>'; .\gradlew.bat bootRun --args='--spring.profiles.active=local,bank-a --server.port=<포트>'`
   - `MOCK_BANK_API_KEY`는 영문 · 숫자로 된 키를 쓴다(예: `openssl rand -hex 32`). 설정한 키의 앞뒤 공백 · 줄바꿈은 떼고 비교하며, 모의 오픈뱅킹이 보내는 키(같은 이름 `MOCK_BANK_API_KEY`)와 값이 같아야 한다. 없거나 공백뿐이면 상태 확인 주소(`/actuator/health` · `liveness` · `readiness`) 말고는 모두 401이다.
   - `SEED_NAME_01` ~ `SEED_NAME_08`(시드 예금주 이름)도 환경 변수로 준다. 계좌 표가 비어 있을 때 시드를 넣으므로, 처음 켤 때 하나라도 비면 빠진 이름을 알리고 뜨지 않는다. 두 은행과 모의 오픈뱅킹에 같은 값을 준다. 이미 시드가 있으면 없어도 뜬다.
   - DB 포트를 바꿨다면 `LOCAL_BANK_DB_PORT`도 준다.
3. 처음 켜면 로그에 `Successfully applied 3 migrations`가 나온다. 표는 `bank_a_mig`(`bank_b_mig`) 계정이 만들고, 서비스는 `bank_a_app`(`bank_b_app`) 계정으로 붙는다. 원장은 넣기만 할 수 있다.

- Compose 없이 띄우려면 테스트 쪽 `TestBankServiceApplication`을 실행한다(명령줄 `.\gradlew.bat bootTestRun`).
- migration 파일은 DB 담당이 원본 스키마에서 만든다. develop에 들어간 파일은 고치지 않는다(이미 올린 DB가 체크섬이 달라 뜨지 않는다). 표를 바꿔야 하면 DB 담당에게 요청하고, 바뀐 부분은 새 번호 파일로 더한다.

## 환경 변수와 배포

로컬 연동은 서비스 설정 또는 팀 Compose 설정에서 주입합니다. 컨테이너와 배포 설정은 운영 문서에서 합의한 방식으로 관리합니다. 비밀값은 실행 환경에서 주입하고 저장소에는 필요한 이름만 기록합니다.
