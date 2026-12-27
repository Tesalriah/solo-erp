# SOLOERP

가상 의류 유통기업 니즈패션의 ERP와 매장 POS, 온라인 Shop을 통합 검증하는 프로젝트입니다. 세 시스템은 독립적으로 빌드되며 각자의 MySQL을 사용합니다.

## Docker로 실행

Docker Desktop의 Linux 엔진을 사용합니다. 처음 설치할 때 `.env.example`을 `.env`로 복사하고 여섯 비밀번호에 각각 다른 값을 설정합니다. 이미 로컬 `.env`가 있다면 기존 값을 사용합니다.

```powershell
docker compose config --quiet
docker compose up -d --build --wait
docker compose ps
```

| 시스템 | 프론트엔드 | 백엔드 상태 | MySQL 개발용 포트 |
|---|---|---|---|
| ERP | http://localhost:3000 | http://localhost:8080/actuator/health | 127.0.0.1:3307 |
| POS | http://localhost:3001 | http://localhost:8081/actuator/health | 127.0.0.1:3308 |
| Shop | http://localhost:3002 | http://localhost:8082/actuator/health | 127.0.0.1:3309 |

기본 Compose에서는 MySQL 포트를 호스트에 게시하지 않습니다. 앱이 기동할 때 Flyway가 해당 시스템의 스키마를 적용합니다. 서비스와 데이터 볼륨은 `docker compose stop`으로 중지 후 보존할 수 있습니다.

## POS 직원 로그인과 매장 재고

[매장 POS](http://localhost:3001)에서 POS 직원 계정으로 로그인한 뒤 상품명, SKU 또는 바코드로 검색합니다. 가용재고는 현재 직원의 ERP 매장에 한정됩니다. ERP에 연결할 수 없으면 화면에 재시도 안내가 표시됩니다.

POS가 ERP에서 직원과 재고를 조회하려면 ERP 서비스 계정에 해당 매장과 `pos-staff:read`, `catalog:read`, `inventory:read` 권한을 부여합니다. POS 프론트엔드를 IDE 백엔드와 함께 실행하면 기본적으로 `http://127.0.0.1:8081`에 연결합니다. 다른 주소가 필요하면 프론트엔드 서버의 `POS_BACKEND_URL`을 설정합니다.

## Shop 고객 로그인 API

Shop 고객 인증을 사용하려면 Docker의 로컬 `.env` 또는 Shop 백엔드의 IDE 실행 환경에 `SHOP_MEMBER_JWT_KEY`를 지정합니다. 암호학적으로 안전하게 생성한 32바이트 이상을 Base64로 인코딩한 전용 키입니다. 같은 환경에서는 재시작 후에도 동일한 키를 사용합니다.

회원 등록 `POST /api/v1/members` 또는 로그인 `POST /api/v1/auth/sessions`로 받은 `accessToken`을 `Authorization: Bearer <token>` 헤더에 넣어 `GET /api/v1/auth/session`으로 본인 정보를 조회합니다. `DELETE /api/v1/auth/session`은 현재 토큰을 폐기합니다. 토큰은 15분 동안 유효합니다.

장바구니 가용재고는 `SHOP_WAREHOUSE_CODE`에 설정한 ERP 물류센터 코드로 조회합니다. 기본값은 `WH-01`입니다. ERP에서 Shop 서버 자격증명에 해당 장소와 `catalog:read`, `inventory:read`를 허용합니다. 장바구니 수량 변경은 실재고와 예약재고를 변경하지 않습니다.

미결제 주문은 고객 JWT와 고유한 `Idempotency-Key`를 보낸 `POST /api/v1/orders`에서 생성합니다. 본문에 `clientOrderId`를 지정합니다. ERP의 Shop 서비스 계정에는 물류센터와 `reservations:read`, `reservations:write`가 추가로 필요합니다. 응답의 `reservationExpiresAt`이 ERP 미결제 예약 만료 시각입니다.

Shop 모의 결제는 `POST /api/v1/orders/{orderId}/payments`로 요청합니다. 고객 JWT, `Idempotency-Key`, 본문의 `clientPaymentId`가 필요합니다. ERP에 등록한 Shop 서비스 계정에 `sales:read`, `sales:write`를 부여하면 결제 원장이 저장된 뒤 ERP 주문을 확정합니다.

Shop은 ERP 출고가 확인되면 본인 주문 상세와 목록에 `SHIPPED`와 출고 시각을 반영합니다. ERP 조회가 지연되면 마지막으로 확인한 주문 상태와 함께 `integrationStatus`를 반환합니다.

Shop 주문 취소는 `POST /api/v1/orders/{orderId}/cancellations`에 고객 JWT, `Idempotency-Key`, 선택적인 `reason`을 보냅니다. 결제·ERP 해제 결과를 기다리는 동안 주문은 `CANCEL_PENDING`입니다. 예약 해제와 필요한 전액 모의 환불이 끝나면 `CANCELLED`를 반환합니다. ERP에서 출고가 먼저 확정됐으면 `409 STATE_CONFLICT`를 반환합니다.

Shop 부분 반품은 출고 후 7일 이내에 `POST /api/v1/orders/{orderId}/returns`로 접수합니다. 고객 JWT와 `Idempotency-Key`, 고객 반품 ID, 원주문 품목 ID와 수량을 보냅니다. ERP Shop 서비스 계정에 `returns:write`와 `returns:read`를 부여하면 반품 접수와 검수·완료 환불 상태 조회를 사용할 수 있습니다. 검수 승인 후 Shop이 부분 모의 환불을 기록하고 ERP에 완료를 전송합니다. ERP 반영 상태는 반품 응답의 `refundIntegrationStatus`로 확인합니다.

## 운영 지표 실행

모니터링을 사용할 때 `.env`에 ERP·POS·Shop 지표 조회 비밀번호와 Grafana 운영자 비밀번호를 각각 다른 값으로 설정합니다. 설정 이름은 `.env.example`에서 확인할 수 있습니다.

```powershell
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml --profile monitoring config --quiet
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml --profile monitoring up -d --build --wait
```

Prometheus의 수집 상태는 [로컬 대상 목록](http://127.0.0.1:9090/targets)에서 확인합니다. [Grafana](http://127.0.0.1:3003)에 기본 사용자 `soloerp-operator`와 설정한 운영자 비밀번호로 접속한 뒤 `SOLOERP 운영 지표` 대시보드를 엽니다. 운영 폴더는 Grafana Admin 역할만 열 수 있습니다. 기존 Grafana 볼륨을 재사용할 때는 현재 운영자 계정과 일치하도록 비밀번호를 설정합니다.

세 백엔드는 전용 내부 관리망에서 지표를 제공합니다. 운영 프로필을 사용하면 업무 포트에서 `/livez`와 `/readyz`로 상태를 확인할 수 있습니다. 관리망 대역과 다른 로컬 Docker 네트워크가 겹치면 `SOLOERP_MONITORING_SUBNET`과 `ERP_METRICS_ADDRESS`, `POS_METRICS_ADDRESS`, `SHOP_METRICS_ADDRESS`를 같은 새 대역으로 맞춥니다.

## IDE와 MySQL Workbench로 실행

DB를 시작할 때만 개발용 포트 오버라이드를 추가합니다. Windows의 기존 MySQL 3306은 그대로 사용합니다.

```powershell
docker compose -f docker-compose.yml -f infrastructure/compose/ide-db.yml up -d --wait erp-db pos-db shop-db
```

Workbench에서 각 포트의 `erp_app`, `pos_app`, `shop_app`과 해당 `.env` 비밀번호를 사용합니다. DB 이름은 각각 `erp_db`, `pos_db`, `shop_db`입니다.

백엔드는 JDK 21을 사용합니다. 실행하는 IDE 프로세스에 해당 DB 비밀번호를 `DB_PASSWORD`로 설정한 뒤 저장소 루트에서 실행합니다. 같은 백엔드를 Docker에서 동시에 실행 중이면 호스트 포트가 겹칩니다.

```powershell
.\gradlew.bat -p erp/backend bootRun
```

프론트엔드는 Node.js 24.14.0과 npm 11.9.0을 사용합니다. 예를 들어 POS는 아래처럼 실행합니다.

```powershell
npm --prefix pos/frontend ci
npm --prefix pos/frontend run dev -- --port 3001
```

각 백엔드는 Spring Boot 4.0.10과 Gradle 9.5.1, 각 화면은 Next.js 16.4.6을 사용합니다. `SPRING_THREADS_VIRTUAL_ENABLED`로 세 백엔드의 가상 스레드를 전환할 수 있습니다.

ERP 프론트엔드를 IDE 개발 모드에서 실행할 때는 `npm --prefix erp/frontend run dev`를 사용합니다. 인증 요청은 같은 프론트엔드 주소를 통해 기본 백엔드 `http://127.0.0.1:8080`으로 전달됩니다. ERP 백엔드를 다른 위치에서 실행하면 프론트엔드 프로세스의 `ERP_BACKEND_URL`을 설정합니다.

POS 부분 반품은 원판매 매장에서 `POST /api/v1/sales/{saleId}/returns`로 접수합니다. ERP POS 서비스 계정에 `returns:read`와 `returns:write`를 부여하면 검수 후 POS가 모의 환불을 기록하고 ERP에 완료를 전송합니다. 반품 조회의 `refundIntegrationStatus`에서 ERP 반영 상태를 확인합니다.

## 로컬 ERP 최초 관리자 준비

사원과 계정을 등록하려면 개발용 ERP MySQL에 본사 관리자가 필요합니다. 개발 DB 연결과 기존 DB 비밀번호 설정을 확인한 뒤, IntelliJ 실행 구성의 **Active profiles**에 `local-employee-bootstrap`을 한 번 추가합니다. 기존 비밀 설정에 필요한 `secret` 프로필은 함께 유지합니다.

같은 실행 구성에서 `ERP_BOOTSTRAP_LOGIN_ID`와 `ERP_BOOTSTRAP_PASSWORD` 환경 변수에 원하는 아이디와 비밀번호를 입력하고 ERP를 실행합니다. 최초 실행은 `HQ_ADMIN` 역할과 관리자 계정을 준비합니다. 이미 해당 역할이 사원에게 배정돼 있으면 기존 계정을 사용합니다. 발급 후 실행 구성에서 초기화 프로필과 두 환경 변수를 제거한 뒤 평소처럼 실행합니다.

최초 관리자로 로그인한 뒤 CSRF 토큰을 다시 받고 `POST /api/v1/admin/employees`로 사원을 등록합니다. 응답의 사원 ID로 `POST /api/v1/admin/employees/{id}/account`에서 계정을 발급하고 `PUT /api/v1/admin/employees/{id}/roles`에서 기존 역할을 지정합니다.
