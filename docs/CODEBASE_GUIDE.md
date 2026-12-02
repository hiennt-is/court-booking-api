# Hướng dẫn đọc codebase: Court Booking API

> Tài liệu này giúp bạn hiểu **toàn bộ project từ trên xuống**: nó làm gì, code nằm ở đâu, một request
> chạy qua những class nào, và **vì sao** code được viết như vậy. Đọc lần lượt từ mục 1 đến mục 6 là đủ
> để tự tin giải thích project khi phỏng vấn. Các mục sau dùng để tra cứu.
>
> Cập nhật: 2026-12-02 · Trạng thái: xong Tuần 1 đến Tuần 3 (103 test)

---

## Mục lục
1. [Project giải quyết vấn đề gì](#1-project-giải-quyết-vấn-đề-gì)
2. [Kiến trúc tổng thể](#2-kiến-trúc-tổng-thể)
3. [Nên đọc code theo thứ tự nào](#3-nên-đọc-code-theo-thứ-tự-nào)
4. [Bản đồ thư mục và package](#4-bản-đồ-thư-mục-và-package)
5. [Database](#5-database)
6. [Vòng đời của một request](#6-vòng-đời-của-một-request)
7. [Từng module chi tiết](#7-từng-module-chi-tiết)
8. [Các luồng nghiệp vụ chính](#8-các-luồng-nghiệp-vụ-chính)
9. [Danh sách API](#9-danh-sách-api)
10. [Cấu hình, profile và biến môi trường](#10-cấu-hình-profile-và-biến-môi-trường)
11. [Test](#11-test)
12. [Chạy project](#12-chạy-project)
13. [Quyết định thiết kế và đánh đổi](#13-quyết-định-thiết-kế-và-đánh-đổi)
14. [Hạn chế đã biết](#14-hạn-chế-đã-biết)
15. [Thuật ngữ](#15-thuật-ngữ)
16. [Bài tập tự kiểm tra](#16-bài-tập-tự-kiểm-tra)

---

## 1. Project giải quyết vấn đề gì

Sân bóng mini, sân cầu lông hay phòng họp nhỏ thường nhận đặt chỗ qua Zalo hoặc điện thoại. Vì vậy hay xảy ra
**đặt trùng giờ**, và chủ sân khó theo dõi lịch.

Project này là một **REST API** (chỉ có backend, chưa có giao diện), cho phép:
- **Khách (USER):** xem sân, xem khung giờ trống, đặt sân, hủy, xem lịch sử đặt sân.
- **Chủ sân (ADMIN):** quản lý sân (tạo, sửa, xóa, ảnh), xác nhận hoặc từ chối booking.

**Điểm kỹ thuật cốt lõi:** khi nhiều người đặt **cùng một sân, cùng một giờ, cùng một lúc**, **chỉ đúng
một người thành công**, những người còn lại nhận `409 Conflict`. Điều này đã được chứng minh bằng test với
10 thread chạy trên PostgreSQL thật.

---

## 2. Kiến trúc tổng thể

```
                 ┌───────────────────────────────────────────────────────────────┐
  Client         │                    Spring Boot application                     │
 (Swagger,       │                                                               │
  curl,     ───► │  Security filter chain ──► Controller ──► Service ──► Repository ──┼──► PostgreSQL
  frontend)      │  (JwtAuthFilter)           (HTTP)        (nghiệp vụ)  (JPA)         │    (Flyway migrations,
                 │        │                                   │                        │     exclusion constraint)
                 │        └──── lỗi ────► GlobalExceptionHandler ◄── lỗi ───┘          │
                 │                                            │                        │
                 │                          publish BookingEvent (sau COMMIT, @Async)  │
                 │                                            ▼                        │
                 │                        BookingEmailListener ──► EmailService ───────┼──► SMTP (Mailpit local)
                 │                                                                     │
                 │  CourtService ──► StorageService (interface) ──► LocalStorageService┼──► thư mục uploads/
                 │                                                   (Tuần 4: S3)      │
                 │                                                                     │
                 │  @Scheduled: BookingExpiryJob (mỗi phút), RefreshTokenCleanupJob (3h sáng)
                 └─────────────────────────────────────────────────────────────────────┘
```

**Kiến trúc nhiều tầng (layered):** mỗi tầng chỉ gọi tầng ngay bên dưới nó.

| Tầng | Trách nhiệm | KHÔNG được làm |
|---|---|---|
| **Controller** | Nhận HTTP, kiểm tra dữ liệu vào (`@Valid`), gọi service, trả DTO | Chứa logic nghiệp vụ, gọi repository |
| **Service** | Nghiệp vụ, transaction (`@Transactional`), ném exception nghiệp vụ | Biết về HTTP (status code, request) |
| **Repository** | Đọc và ghi DB | Chứa logic nghiệp vụ |
| **Entity** | Ánh xạ bảng DB | Bị trả thẳng ra API |
| **DTO** | Hình dạng dữ liệu vào và ra API | Chứa logic |

**Tổ chức theo feature (không theo layer):** code của "sân" nằm chung trong package `court/`, code của
"booking" nằm trong `booking/`. Muốn hiểu chức năng nào thì mở đúng một thư mục đó.

---

## 3. Nên đọc code theo thứ tự nào

Đừng đọc theo thứ tự abc. Hãy đi theo con đường **một request thật** đi qua:

| Bước | Đọc file | Để hiểu |
|---|---|---|
| 1 | [V1__init.sql](../src/main/resources/db/migration/V1__init.sql), [V2__booking_no_overlap.sql](../src/main/resources/db/migration/V2__booking_no_overlap.sql) | Dữ liệu trông như thế nào |
| 2 | [User](../src/main/java/com/example/courtbooking/user/User.java), [Court](../src/main/java/com/example/courtbooking/court/Court.java), [Booking](../src/main/java/com/example/courtbooking/booking/Booking.java) | Bảng được ánh xạ sang Java ra sao |
| 3 | [application.yml](../src/main/resources/application.yml) | App được cấu hình thế nào |
| 4 | [SecurityConfig](../src/main/java/com/example/courtbooking/config/SecurityConfig.java) → [JwtAuthFilter](../src/main/java/com/example/courtbooking/security/JwtAuthFilter.java) → [JwtService](../src/main/java/com/example/courtbooking/security/JwtService.java) | Ai được gọi API nào |
| 5 | [AuthController](../src/main/java/com/example/courtbooking/auth/AuthController.java) → [AuthService](../src/main/java/com/example/courtbooking/auth/AuthService.java) | Đăng ký, đăng nhập, token |
| 6 | [CourtController](../src/main/java/com/example/courtbooking/court/CourtController.java) → [CourtService](../src/main/java/com/example/courtbooking/court/CourtService.java) | Một feature CRUD đơn giản, **đọc cái này trước booking** |
| 7 | [BookingController](../src/main/java/com/example/courtbooking/booking/BookingController.java) → [BookingService](../src/main/java/com/example/courtbooking/booking/BookingService.java) → [BookingRepository](../src/main/java/com/example/courtbooking/booking/BookingRepository.java) | ⭐ **Phần quan trọng nhất** |
| 8 | [GlobalExceptionHandler](../src/main/java/com/example/courtbooking/common/GlobalExceptionHandler.java) | Lỗi biến thành JSON như thế nào |
| 9 | [BookingConcurrencyIntegrationTest](../src/test/java/com/example/courtbooking/booking/BookingConcurrencyIntegrationTest.java) | Bằng chứng chống đặt trùng |
| 10 | Phần còn lại: `storage/`, `notification/`, các job | Tính năng phụ |

> 💡 Mẹo: mở Swagger (`/swagger-ui.html`), gọi một API, rồi đặt **breakpoint** ở controller, service, repository
> để thấy code chạy thật. Hiểu nhanh hơn rất nhiều so với chỉ đọc.

---

## 4. Bản đồ thư mục và package

```
new_web/
├── pom.xml                      Thư viện (Maven). Spring Boot 4.2 quản lý phiên bản
├── docker-compose.yml           Postgres + Mailpit cho dev; service "app" (profile app) chạy cả stack
├── Dockerfile                   Build image 2 giai đoạn (JDK build → JRE run), user không phải root
├── deploy/                      Production trên EC2: docker-compose.prod.yml, nginx/, scripts/ (setup, deploy, SSM, HTTPS)
├── .github/workflows/ci-cd.yml  CI/CD: test → build image (GHCR) → deploy qua SSM
├── PLAN.md                      Kế hoạch và tiến độ (chỉ ở máy local, không đưa lên Git)
├── README.md                    Giới thiệu cho nhà tuyển dụng
├── docs/CODEBASE_GUIDE.md       ← bạn đang đọc
├── docs/DEPLOY_AWS.md           Hướng dẫn deploy AWS từng bước
└── src/
    ├── main/
    │   ├── java/com/example/courtbooking/   (xem bảng dưới)
    │   └── resources/
    │       ├── application.yml              Cấu hình chung (có giá trị mặc định cho dev)
    │       ├── application-prod.yml         Profile prod: secret KHÔNG có mặc định
    │       └── db/migration/V1, V2          Flyway: lịch sử thay đổi schema
    └── test/java/com/example/courtbooking/  Test (xem mục 11)
```

| Package | File chính | Vai trò |
|---|---|---|
| *(gốc)* | `CourtBookingApplication` | Hàm `main`, khởi động Spring |
| `config/` | `SecurityConfig`, `AsyncConfig`, `AppConfig`, `OpenApiConfig`, `AdminSeeder` | Cấu hình toàn app: bảo mật, async và scheduler, `Clock`, Swagger, tạo admin |
| `security/` | `JwtService`, `JwtAuthFilter`, `UserPrincipal`, `UserDetailsServiceImpl`, `JwtProperties` | Tạo và kiểm tra JWT, xác định "request này của ai" |
| `auth/` | `AuthController`, `AuthService`, `RefreshToken`, `RefreshTokenCleanupJob`, `dto/` | Đăng ký, đăng nhập, refresh, logout |
| `user/` | `User`, `Role`, `UserRepository` | Người dùng |
| `court/` | `CourtController`, `CourtService`, `CourtSpecifications`, `Court`, `CourtType`, `dto/` | Sân: CRUD, lọc, ảnh |
| `booking/` | `BookingController`, `BookingService`, `BookingRepository`, `Booking`, `BookingEvent`, `BookingExpiryJob`, `BookingProperties`, `dto/` | ⭐ Đặt sân, khung giờ trống, chống đặt trùng, tự hủy |
| `storage/` | `StorageService` (interface), `LocalStorageService`, `ImageType`, `LocalStorageWebConfig` | Lưu file ảnh |
| `notification/` | `EmailService`, `BookingEmailListener` | Gửi email khi booking thay đổi |
| `common/` | `GlobalExceptionHandler`, `ApiError`, `PageResponse`, `exception/` | Dùng chung: định dạng lỗi, phân trang |

---

## 5. Database

### 5.1. Sơ đồ quan hệ (ERD)

```
┌──────────────────────┐          ┌───────────────────────────┐          ┌───────────────────────┐
│ users                │          │ bookings                  │          │ courts                │
├──────────────────────┤          ├───────────────────────────┤          ├───────────────────────┤
│ id            PK     │◄────┐    │ id             PK         │    ┌────►│ id             PK     │
│ email         UNIQUE │     └────┤ user_id        FK         │    │     │ name                  │
│ password_hash        │          │ court_id       FK         ├────┘     │ type   (enum chữ)     │
│ full_name            │          │ start_time  TIMESTAMPTZ   │          │ price_per_hour NUMERIC│
│ role  USER|ADMIN     │          │ end_time    TIMESTAMPTZ   │          │ open_time   TIME      │
│ created_at           │          │ total_price NUMERIC(12,2) │          │ close_time  TIME      │
└──────────┬───────────┘          │ status PENDING|CONFIRMED| │          │ image_url  (key ảnh)  │
           │ 1                    │        CANCELLED          │          │ active  (xóa mềm)     │
           │                      │ created_at                │          └───────────────────────┘
           │ n                    │ version   (@Version)      │
┌──────────▼───────────┐          └───────────────────────────┘
│ refresh_tokens       │           🔒 bookings_no_overlap: không có 2 booking chưa hủy
├──────────────────────┤              nào trùng giờ trên cùng một sân
│ id, user_id FK       │
│ token_hash  UNIQUE   │  ← chỉ lưu SHA-256, không lưu token gốc
│ expires_at           │
└──────────────────────┘
```

### 5.2. Những điều cần biết
- **Flyway quản lý schema.** Hibernate chỉ *kiểm tra* (`ddl-auto: validate`), không tự tạo bảng. Muốn đổi schema
  thì tạo file mới `V3__...sql`. **Không bao giờ sửa file migration đã chạy.**
- **Thời gian:** cột kiểu `TIMESTAMPTZ`, Java dùng `Instant` (luôn là UTC). Client gửi giờ địa phương
  (`08:00` ngày `2026-12-05`), và `BookingService` đổi sang `Instant` theo múi giờ `app.booking.zone`.
- **Tiền:** dùng `NUMERIC(12,2)` và `BigDecimal`, **không dùng `double`** (vì `0.1 + 0.2 ≠ 0.3`).
- **Xóa mềm:** "xóa" sân chỉ đặt `active = false`, vì booking cũ vẫn trỏ tới sân đó (khóa ngoại).
- **CHECK constraint:** `start_time < end_time`, `open_time < close_time`, giá ≥ 0. DB tự chặn dữ liệu sai,
  kể cả khi code Java có bug. Ràng buộc này từng **bắt được một bug múi giờ thật**: `hibernate.jdbc.time_zone` làm giờ mở cửa 06:00 bị lưu thành 23:00.
- **Exclusion constraint** (V2): lớp bảo vệ cuối cùng chống đặt trùng. Xem mục 8.2.

---

## 6. Vòng đời của một request

Ví dụ: `POST /api/bookings` với header `Authorization: Bearer eyJ...`

```
 ① JwtAuthFilter            Đọc token → JwtService kiểm tra chữ ký và hạn → lấy email
                            → UserDetailsServiceImpl lấy user từ DB → đặt vào SecurityContext
                            (token sai thì KHÔNG báo lỗi, request đi tiếp dưới dạng ẩn danh)
 ② AuthorizationFilter      Luật trong SecurityConfig: URL này cần đăng nhập? Chưa đăng nhập → 401
 ③ BookingController.create @Valid kiểm tra CreateBookingRequest → sai → 400 kèm fieldErrors
                            @AuthenticationPrincipal lấy user từ SecurityContext
 ④ BookingService.create    @Transactional mở transaction
                            khóa sân (FOR UPDATE) → kiểm tra quy tắc → kiểm tra trùng → lưu
                            → publish BookingEvent
 ⑤ BookingRepository        Hibernate sinh SQL → PostgreSQL
 ⑥ COMMIT                   Transaction kết thúc, khóa sân được nhả
 ⑦ BookingEmailListener     (thread nền async-*) gửi email "Booking received"
 ⑧ Response                 201 + BookingResponse (JSON)

 Có exception ở bất kỳ bước nào ──► GlobalExceptionHandler ──► JSON ApiError với status phù hợp
```

### Định dạng lỗi chung (`ApiError`)
```json
{ "timestamp": "...", "status": 409, "error": "Conflict",
  "message": "This time slot is already booked", "path": "/api/bookings" }
```

### Exception nào trả status nào

| Ném ra | HTTP | Ví dụ |
|---|---|---|
| `MethodArgumentNotValidException` (`@Valid` fail) | 400 + `fieldErrors` | Thiếu `courtId` |
| `BadRequestException` | 400 | Đặt giờ quá khứ |
| JSON hỏng, sai kiểu, `sort` sai field, thiếu tham số | 400 | `type=ABC` |
| `BadCredentialsException` | 401 | Sai mật khẩu |
| `InvalidTokenException`, chưa đăng nhập | 401 | Refresh token đã dùng |
| `AccessDeniedException` (`@PreAuthorize`) | 403 | USER tạo sân |
| `NotFoundException` | 404 | Sân không tồn tại |
| `ConflictException` | 409 | Trùng giờ, email đã đăng ký, xóa sân còn booking |
| `DataIntegrityViolationException` | 409 | DB constraint chặn |
| Optimistic hoặc pessimistic lock fail | 409 | Hai người sửa cùng lúc |
| File > 5MB | 413 | |
| `TooManyRequestsException` | 429 + header `Retry-After` | Đăng nhập sai quá nhiều lần |
| Sai `Content-Type` | 415 | |
| Mọi lỗi khác | 500 (log stack trace) | Bug |

> **Nguyên tắc:** service chỉ `throw new ConflictException(...)`, **không biết gì về HTTP**. Việc đổi
> exception thành status code chỉ diễn ra ở `GlobalExceptionHandler`.

---

## 7. Từng module chi tiết

### 7.1. Bảo mật và xác thực (`security/`, `auth/`, `config/SecurityConfig`)

**Hai loại token:**

| | Access token | Refresh token |
|---|---|---|
| Dạng | JWT có chữ ký (HS256) | Chuỗi ngẫu nhiên 32 byte |
| Sống | 15 phút | 7 ngày |
| Gửi kèm | Mọi request (`Authorization: Bearer`) | Chỉ khi gọi `/refresh` và `/logout` |
| Server kiểm tra | Chữ ký và hạn, không cần DB | Tra trong DB (bằng bản băm) |
| Thu hồi được không | Không, chỉ chờ hết hạn | Có, xóa bản ghi |

**Các điểm đáng chú ý:**
- `JwtAuthFilter` **không bao giờ chặn request**. Nó chỉ trả lời câu hỏi "bạn là ai". Việc chặn do
  `AuthorizationFilter` làm, theo luật trong `SecurityConfig`. Lỗi 401/403 được chuyển về
  `GlobalExceptionHandler` để có cùng định dạng JSON.
- **CSRF tắt** vì API xác thực bằng header, không dùng cookie. **STATELESS**: server không giữ session.
- **Refresh token xoay vòng:** mỗi lần refresh, token cũ bị xóa và token mới được cấp. Nếu hai request cùng dùng
  một token, câu `DELETE` quyết định ai thắng: chỉ request nào xóa được 1 dòng mới thành công.
- **Logout là API công khai:** chỉ cần refresh token trong body. Nếu bắt phải có access token, người dùng
  quay lại sau 15 phút sẽ không logout được.
- **Đăng ký luôn tạo USER.** ADMIN chỉ được tạo qua `AdminSeeder` từ biến môi trường.
- Mật khẩu băm bằng **BCrypt** (có salt, cố ý chậm), giới hạn tối đa 72 ký tự vì BCrypt chỉ đọc 72 byte.
- Sai email hay sai mật khẩu đều báo chung *"Invalid email or password"*, để không lộ email nào đã đăng ký.
- **Chống dò mật khẩu** ([LoginAttemptService](../src/main/java/com/example/courtbooking/auth/LoginAttemptService.java)): ba bộ đếm, sai quá ngưỡng trong 15 phút thì khóa 15 phút, trả **429** kèm `Retry-After`:

  | Bộ đếm | Ngưỡng | Chặn | Khóa ai |
  |---|---|---|---|
  | email + IP | 5 | Một máy dò mật khẩu một người | **Chỉ máy đó**. Chủ tài khoản ở máy khác vẫn vào được |
  | IP | 20 | Một máy thử nhiều email | Máy đó |
  | email (mọi IP) | 50 | Nhiều máy cùng dò một tài khoản | Email đó ở mọi nơi |

  Vì sao không chỉ đơn giản là "5 lần mỗi email"? Vì khi đó ai biết email của bạn cũng có thể cố tình nhập sai 5 lần để **khóa bạn**. Khóa theo cặp email + IP thì kẻ xấu chỉ khóa được máy của chính họ; muốn khóa chủ tài khoản phải dùng khoảng 10 IP. Trong lúc bị khóa, **nhập đúng mật khẩu cũng bị từ chối**. Đăng nhập thành công chỉ xóa bộ đếm **email + IP** của máy đó. Bộ đếm nằm trong bộ nhớ (`ConcurrentHashMap`, `compute()` để cập nhật nguyên tử), có job dọn mỗi 10 phút.
- Phân quyền theo method bằng `@PreAuthorize("hasRole('ADMIN')")`. `hasRole` tự thêm tiền tố `ROLE_`,
  khớp với `UserPrincipal.getAuthorities()`.

### 7.2. Sân (`court/`)
- CRUD chuẩn. Xóa là **xóa mềm**. Cập nhật dựa vào **dirty checking**: sửa field bên trong
  `@Transactional` là Hibernate tự sinh `UPDATE`, không cần gọi `save()`.
- **Lọc động** bằng `Specification` ([CourtSpecifications](../src/main/java/com/example/courtbooking/court/CourtSpecifications.java)):
  mỗi tham số (`type`, `minPrice`, `maxPrice`) có thì thêm điều kiện, không có thì bỏ qua. Một hàm thay cho 8 method.
- `minPrice > maxPrice` trả 400. So sánh `BigDecimal` phải dùng `compareTo`, không dùng `equals`.
- Phân trang: `?page=0&size=10&sort=pricePerHour,desc`, `size` tối đa 50 (`max-page-size`).
- **Bảo vệ booking khi sửa hoặc xóa sân:** xóa sân còn booking chưa kết thúc thì trả **409**. Đổi giờ mở cửa mà làm một booking sắp tới rơi ra ngoài thì trả **409**. Đổi tên hay đổi giá thì vẫn được, vì booking cũ giữ giá lúc đặt. `update` và `delete` lấy **cùng khóa `FOR UPDATE`** với lúc đặt sân, nên không ai đặt chen vào được giữa lúc kiểm tra và lúc sửa.

### 7.3. Đặt sân (`booking/`) ⭐
Xem chi tiết các luồng ở mục 8. Tóm tắt quy tắc khi tạo booking:

| Quy tắc | Lỗi |
|---|---|
| Sân tồn tại và đang hoạt động | 404 |
| Bắt đầu và kết thúc đúng giờ chẵn (`08:00`, không phải `08:30`) | 400 |
| Từ 1 đến 4 tiếng (`app.booking.max-hours`) | 400 |
| Nằm trong giờ mở cửa của sân | 400 |
| Không phải giờ quá khứ | 400 |
| Không đặt trước quá 30 ngày (`max-days-ahead`) | 400 |
| Không trùng booking chưa hủy | **409** |

Giá = `pricePerHour × số giờ`. Giá được lưu luôn vào booking, nên sau này đổi giá sân thì booking cũ không đổi.

**Trạng thái booking:**
```
            confirm (ADMIN)
  PENDING ─────────────────► CONFIRMED
     │                           │
     │ reject (ADMIN)            │ cancel (chủ booking hoặc ADMIN, trước giờ bắt đầu)
     │ cancel (chủ booking hoặc ADMIN)
     │ quá 15 phút chưa xác nhận (BookingExpiryJob)
     ▼                           ▼
  CANCELLED ◄────────────────────┘     (CANCELLED thì slot trống trở lại)
```

### 7.4. Lưu ảnh (`storage/`)
- `StorageService` là **interface**. Bản hiện tại `LocalStorageService` lưu vào thư mục `uploads/`.
  `S3StorageService` dùng cho production (bucket private, ảnh phát qua **presigned URL** có hạn 15 phút, quyền lấy từ IAM role của EC2, không có access key). Biến `app.storage.type` (`local` hoặc `s3`) chọn bản nào được tạo (`@ConditionalOnProperty`), và `CourtService` không phải sửa gì.
- **DB lưu key** (`courts/7/uuid.png`), **không lưu URL**. URL được tạo mỗi lần trả response, vì URL ký sẵn
  (presigned) của S3 sẽ hết hạn.
- **Bảo mật:** kiểm tra **magic bytes** (vài byte đầu của file) thay vì tin `Content-Type` do client gửi.
  Tên file do server tự đặt bằng UUID. Key nào đi ra ngoài thư mục `uploads/` đều bị chặn (path traversal).
  Tối đa 5MB.
- Ảnh cũ chỉ bị xóa **sau khi DB commit** (`TransactionSynchronization.afterCommit`).

### 7.5. Email (`notification/`)
```
BookingService ──publishEvent(BookingEvent)──► chờ COMMIT ──► thread async-* ──► EmailService ──► SMTP
```
- `@TransactionalEventListener(AFTER_COMMIT)`: booking bị rollback (ví dụ 409) thì **không** gửi email.
- `@Async`: gửi ở thread nền, API không phải chờ mail server.
- `BookingEvent` chỉ chứa **dữ liệu thuần**, không chứa entity, vì listener chạy khi transaction đã đóng.
- Lỗi SMTP chỉ ghi log, không ném ra. Health check của mail cũng đã **tắt**, để SMTP chết không làm cả app bị coi là DOWN.

### 7.6. Job chạy định kỳ
| Job | Lịch | Làm gì |
|---|---|---|
| [BookingExpiryJob](../src/main/java/com/example/courtbooking/booking/BookingExpiryJob.java) | Mỗi 1 phút (`fixedDelay`) | Hủy booking `PENDING` tạo quá 15 phút trước, bằng một câu `UPDATE`. Câu này **tự tăng `version`** vì lệnh cập nhật hàng loạt bỏ qua `@Version` |
| [RefreshTokenCleanupJob](../src/main/java/com/example/courtbooking/auth/RefreshTokenCleanupJob.java) | 03:00 hằng ngày (cron) | Xóa refresh token hết hạn |

### 7.7. Dùng chung (`common/`)
- `ApiError`: định dạng lỗi duy nhất của toàn API.
- `PageResponse<T>`: bọc kết quả phân trang (`content`, `page`, `size`, `totalElements`, `totalPages`). Không trả thẳng
  object `Page` của Spring vì JSON của nó lộn xộn và không ổn định giữa các phiên bản.
- `exception/`: `BadRequestException` (400), `InvalidTokenException` (401), `NotFoundException` (404),
  `ConflictException` (409).

### 7.8. Cấu hình (`config/`)
- `AppConfig`: bean `Clock`. Mọi chỗ cần "bây giờ" đều inject `Clock`, nên test cố định được thời gian bằng `Clock.fixed`.
- `AsyncConfig`: bật `@EnableAsync` và `@EnableScheduling`.
- `OpenApiConfig`: thông tin Swagger và nút Authorize.
- `AdminSeeder`: tạo admin lúc khởi động nếu chưa có.

---

## 8. Các luồng nghiệp vụ chính

### 8.1. Đăng nhập và gọi API
```
POST /api/auth/login {email, password}
  → AuthService.login → AuthenticationManager (UserDetailsServiceImpl + BCrypt)
  → JwtService.generateAccessToken + tạo refresh token ngẫu nhiên (lưu SHA-256 vào DB)
  ← {accessToken, refreshToken, expiresIn: 900}

GET /api/auth/me   Authorization: Bearer <accessToken>
  → JwtAuthFilter → SecurityContext → AuthController.me(@AuthenticationPrincipal)

(sau 15 phút, access token hết hạn → 401)
POST /api/auth/refresh {refreshToken} → xóa token cũ, cấp cặp mới
```

### 8.2. ⭐ Đặt sân và chống đặt trùng
Code: `BookingService.create`

```
Request A ──┐                         ┌─ [có khóa] kiểm tra quy tắc → kiểm tra trùng: KHÔNG → INSERT → COMMIT
Request B ──┼─► SELECT ... FOR UPDATE ┤      (nhả khóa)
Request C ──┘   trên dòng của sân 8   └─ B, C CHỜ ... lần lượt được vào → kiểm tra trùng: CÓ → 409
```

**Hai lớp bảo vệ:**

| Lớp | Ở đâu | Vai trò |
|---|---|---|
| 1. Khóa dòng của sân | `CourtRepository.findActiveByIdForUpdate` (`@Lock(PESSIMISTIC_WRITE)`) | Request vào **cùng một sân** phải xếp hàng, nên bước kiểm tra trùng đáng tin. Người thua nhận **409 rõ ràng**. Các sân khác vẫn chạy song song |
| 2. Exclusion constraint | `V2__booking_no_overlap.sql` | Dù code có bug hay bị bỏ qua, **DB vẫn không cho trùng**. Handler đổi lỗi này thành 409 |

```sql
EXCLUDE USING gist (court_id WITH =, tstzrange(start_time, end_time, '[)') WITH &&)
WHERE (status <> 'CANCELLED')
-- cùng sân (=), khoảng thời gian chồng nhau (&&) → bị từ chối
-- '[)': tính giờ bắt đầu, không tính giờ kết thúc → 08-09 và 09-10 KHÔNG trùng
-- booking đã hủy không tính → hủy xong thì slot trống trở lại
```

**Vì sao cần cả hai lớp?** Đã thử bỏ lớp 1: DB vẫn chặn được đặt trùng, nhưng các request thua bị **deadlock**
và trả 500. Kết luận: **khóa giúp người dùng nhận câu trả lời rõ ràng, constraint bảo đảm dữ liệu không bao giờ sai.**

**Điều kiện hai khoảng thời gian trùng nhau** (dùng trong `existsOverlapping`):
`A.start < B.end AND A.end > B.start`

### 8.3. Hủy, xác nhận, từ chối
- **Hủy** (`cancel`): chủ booking hoặc ADMIN, booking chưa bắt đầu và chưa bị hủy. Người khác gọi thì nhận
  **404 thay vì 403**, để không lộ rằng booking đó tồn tại.
- **Xác nhận hoặc từ chối** (ADMIN): chỉ áp dụng cho `PENDING`, ngược lại trả 409.
- Hai người sửa cùng lúc: `@Version` phát hiện, người sau nhận 409.

### 8.4. Xem khung giờ trống
`GET /api/courts/{id}/availability?date=2026-12-05` (công khai)

Code lấy các booking chưa hủy của ngày đó, rồi duyệt từng giờ từ giờ mở cửa đến giờ đóng cửa. Mỗi slot có trạng thái:
`PAST` (đã bắt đầu), `BOOKED` (trùng với một booking), hoặc `AVAILABLE`.

### 8.5. Upload ảnh
```
POST /api/courts/{id}/image (multipart, ADMIN)
  → ImageType.detect (magic bytes) → key = courts/{id}/{uuid}.{ext}
  → storageService.store → court.imageUrl = key
  → sau COMMIT: xóa file ảnh cũ
  ← CourtResponse với imageUrl = /uploads/courts/{id}/{uuid}.png
```

---

## 9. Danh sách API

| Method | URL | Quyền | Thành công |
|---|---|---|---|
| POST | `/api/auth/register` | Công khai | 201 |
| POST | `/api/auth/login` | Công khai (429 nếu sai quá nhiều lần) | 200 |
| POST | `/api/auth/refresh` | Công khai (cần refresh token) | 200 |
| POST | `/api/auth/logout` | Công khai (cần refresh token) | 204 |
| GET | `/api/auth/me` | Đăng nhập | 200 |
| GET | `/api/courts?type=&minPrice=&maxPrice=&page=&size=&sort=` | Công khai | 200 |
| GET | `/api/courts/{id}` | Công khai | 200 |
| POST | `/api/courts` | ADMIN | 201 |
| PUT | `/api/courts/{id}` | ADMIN (409 nếu giờ mới làm lệch booking sắp tới) | 200 |
| DELETE | `/api/courts/{id}` | ADMIN (409 nếu còn booking chưa kết thúc) | 204 |
| POST | `/api/courts/{id}/image` | ADMIN | 200 |
| GET | `/api/courts/{id}/availability?date=` | Công khai | 200 |
| POST | `/api/bookings` | Đăng nhập | 201 |
| GET | `/api/bookings/me` | Đăng nhập | 200 |
| POST | `/api/bookings/{id}/cancel` | Chủ booking hoặc ADMIN | 200 |
| GET | `/api/bookings?status=` | ADMIN | 200 |
| POST | `/api/bookings/{id}/confirm` | ADMIN | 200 |
| POST | `/api/bookings/{id}/reject` | ADMIN | 200 |
| GET | `/uploads/**` | Công khai | 200 (file ảnh) |
| GET | `/actuator/health` | Công khai | 200 |

Swagger UI: `/swagger-ui.html`

---

## 10. Cấu hình, profile và biến môi trường

| File | Khi nào dùng |
|---|---|
| `application.yml` | Luôn được nạp. Có **giá trị mặc định cho dev** để chạy local ngay không cần cấu hình gì |
| `application-prod.yml` | Khi `SPRING_PROFILES_ACTIVE=prod` (Docker image tự đặt). **Secret không có mặc định**: thiếu thì app dừng ngay |

> ⚠️ Vì sao có profile prod: các giá trị mặc định cho dev (JWT key, mật khẩu `Admin@123`) nằm **công khai trong repo**.
> Nếu lên production mà quên đặt biến môi trường, ai cũng có thể tự ký token ADMIN. Với profile prod,
> thiếu `JWT_SECRET` thì app dừng và báo: `app.jwt.secret (env JWT_SECRET) is missing or not valid Base64`.

| Biến môi trường | Ý nghĩa | Mặc định (dev) |
|---|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Kết nối PostgreSQL | DB của docker compose |
| `JWT_SECRET` | Khóa ký JWT (Base64, ≥ 256 bit) | Khóa dev. **Bắt buộc đặt trên prod** |
| `JWT_ACCESS_TTL`, `JWT_REFRESH_TTL` | Thời hạn token | `15m`, `7d` |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD` | Tài khoản admin tạo lúc khởi động | `admin@courtbooking.local` / `Admin@123` |
| `BOOKING_ZONE` | Múi giờ của sân | `Asia/Ho_Chi_Minh` |
| `BOOKING_PENDING_TIMEOUT` | Thời gian tối đa cho booking PENDING | `15m` |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_FROM` | SMTP | Mailpit `localhost:1025` |
| `STORAGE_LOCAL_DIR` | Thư mục lưu ảnh | `uploads` |
| `SERVER_PORT` | Cổng HTTP | `8080` |

---

## 11. Test

**103 test**, chạy bằng `./mvnw verify` trong khoảng 30 giây. Chỉ cần Docker đang chạy (Testcontainers tự bật Postgres),
**không cần** `docker compose up`.

```
        ▲  Integration (Postgres thật qua Testcontainers): ít, chậm hơn, kiểm tra cả hệ thống
       ╱ ╲   BookingConcurrencyIntegrationTest, BookingApiIntegrationTest,
      ╱   ╲  BookingSideEffectsIntegrationTest, CourtBookingApplicationTests
     ╱─────╲
    ╱       ╲  Unit (Mockito, không có DB): nhiều, mỗi test vài mili giây
   ╱         ╲ BookingServiceTest, AuthServiceTest, CourtServiceTest, JwtServiceTest, ImageTypeTest, ...
  ▔▔▔▔▔▔▔▔▔▔▔▔▔
```

| Test | Chứng minh điều gì |
|---|---|
| `BookingConcurrencyIntegrationTest` | ⭐ 10 thread cùng đặt một slot: 1 thành công, 9 nhận 409; các sân khác nhau không chặn nhau; DB tự chặn khi bỏ qua service |
| `BookingApiIntegrationTest` | Toàn bộ luồng qua HTTP thật: JWT, 401/403, đặt sân, 409, hủy, logout khi không có access token |
| `BookingSideEffectsIntegrationTest` | Email gửi sau commit, từ thread `async-*`; bị 409 thì không có email; job tự hủy giải phóng slot |
| `BookingServiceTest` | Mọi quy tắc nghiệp vụ, với thời gian cố định (`Clock.fixed`) |
| `AuthServiceTest` | Token chỉ lưu bản băm, xoay vòng, thua "cuộc đua xóa" thì 401; tài khoản bị khóa thì không kiểm tra mật khẩu |
| `LoginAttemptServiceTest` | Khóa máy sau 5 lần sai nhưng **chủ tài khoản ở máy khác vẫn vào được**; khóa theo IP; tấn công từ 10 máy bị chặn ở 50 lần; hết khóa thì đếm lại; đăng nhập thành công không xóa bộ đếm IP và email (dùng `MutableClock` để tua thời gian) |
| `CourtServiceTest` | Xóa hoặc thu hẹp giờ khi còn booking thì 409, dùng đúng khóa sân |
| `GlobalExceptionHandlerTest` | Các lỗi hiếm (constraint, deadlock, optimistic lock) đều trả 409 |
| `ImageTypeTest`, `LocalStorageServiceTest` | File giả dạng ảnh bị chặn, path traversal bị chặn |
| `S3StorageServiceTest`, `StorageSelectionIntegrationTest` | Upload và xóa đúng bucket và key; presigned URL có hạn 15 phút và có chữ ký, không lộ secret (không cần tài khoản AWS); `type=s3` thì chỉ có bean S3 được tạo |
| `ForwardedClientIpIntegrationTest` | Chạy Tomcat thật: sau proxy, giới hạn đăng nhập dùng IP thật từ `X-Forwarded-For`. Đặt sai cấu hình thì test fail, mọi người dùng bị khóa chung |
| `JwtServiceTest` | Token hết hạn, giả mạo, secret thiếu hoặc quá ngắn |

**Kỹ thuật cần nhớ:**
- `@ExtendWith(MockitoExtension.class)` + `@Mock`: thay dependency bằng đồ giả. `when(...).thenReturn(...)` để dạy đồ giả, `verify(...)` để kiểm tra nó được gọi.
- `ArgumentCaptor`: bắt lấy object được truyền vào mock để kiểm tra nội dung.
- `Clock.fixed(...)`: đóng băng thời gian.
- `CountDownLatch`: giữ 10 thread ở vạch xuất phát rồi thả cùng lúc.
- `@MockitoBean`: thay một bean trong Spring context bằng mock (dùng cho `JavaMailSender`).
- Test integration **không** đặt `@Transactional`, để mỗi thread commit thật như request thật.

---

## 12. Chạy project

```bash
# Phát triển: DB và Mailpit chạy trong Docker, app chạy từ IDE hoặc terminal
docker compose up -d
./mvnw spring-boot:run            # Windows: .\mvnw.cmd spring-boot:run
# Cổng 8080 bị chiếm thì: $env:SERVER_PORT=8081 (PowerShell)

# Chạy toàn bộ trong container (giống production)
docker compose --profile app up -d --build      # APP_PORT=8082 nếu 8080 bận

# Test
./mvnw verify
```
- Swagger: http://localhost:8080/swagger-ui.html
- Email đã gửi: http://localhost:8025 (Mailpit)
- Admin dev: `admin@courtbooking.local` / `Admin@123`

---

## 13. Quyết định thiết kế và đánh đổi

Đây cũng là những câu hỏi phỏng vấn hay gặp.

| Quyết định | Lý do | Đánh đổi |
|---|---|---|
| Khóa dòng (pessimistic) khi tạo booking | Đặt trùng là lỗi nghiêm trọng, và tranh chấp chỉ xảy ra trong phạm vi một sân | Request cùng sân phải chờ nhau (vài mili giây) |
| Optimistic (`@Version`) khi đổi trạng thái | Hiếm khi tranh chấp, không cần khóa | Người sau nhận 409 và phải thử lại |
| Exclusion constraint trong DB | Bảo đảm cuối cùng, không phụ thuộc code | Chỉ có ở PostgreSQL |
| JWT 15 phút + refresh token lưu DB | Nhanh (không query DB để kiểm tra token) mà vẫn thu hồi được | Access token không thu hồi được trong 15 phút |
| Lưu bản băm của refresh token | Lộ DB thì token vẫn không dùng được | Không có |
| `JwtAuthFilter` lấy user từ DB mỗi request | User bị xóa hoặc đổi quyền có hiệu lực ngay | Thêm 1 query mỗi request |
| Trả DTO và dùng HTTP status, không bọc `{success, data}` | Đúng chuẩn REST, công cụ giám sát hiểu đúng | Frontend xử lý 2 dạng JSON (dữ liệu hoặc `ApiError`) |
| Email `@Async` + `AFTER_COMMIT` | Không làm chậm API, không gửi nhầm | Email có thể mất nếu app tắt đúng lúc (chưa có hàng đợi) |
| Xóa mềm sân | Giữ lịch sử, không vỡ khóa ngoại | Mọi query phải lọc `active = true` |
| Lưu key ảnh, tạo URL lúc trả response | Đổi sang S3 presigned không phải sửa DB | Mỗi response tốn thêm một lần tạo URL |
| Inject `Clock` | Test được logic phụ thuộc thời gian | Thêm một dependency |
| Tổ chức package theo feature | Dễ tìm, dễ tách module | Code dùng chung phải đặt ở `common/` |
| Testcontainers thay H2 | Test đúng engine thật (constraint, `tstzrange`) | Cần Docker, chậm hơn vài giây |

---

## 14. Hạn chế đã biết

Đây là những điểm mình phát hiện khi review (2026-12-01) nhưng **chưa sửa** vì cần bạn quyết định về nghiệp vụ,
hoặc thuộc phạm vi sau này. Nói ra được những điểm này khi phỏng vấn cho thấy bạn hiểu hệ thống thật sự.

| Hạn chế | Hậu quả | Hướng xử lý |
|---|---|---|
| Booking bị tự hủy (quá 15 phút) **không có email báo** | Khách không biết slot đã mất | Lấy danh sách trước khi UPDATE rồi publish event |
| Chưa có **CORS** | Frontend ở domain khác bị trình duyệt chặn | Cấu hình `CorsConfigurationSource` khi có frontend |
| Bộ đếm đăng nhập sai nằm **trong bộ nhớ** | Mất khi restart, không chia sẻ giữa nhiều server | Chuyển sang Redis khi chạy nhiều instance |
| Kẻ xấu có **từ 10 IP trở lên** vẫn khóa được một tài khoản 15 phút | Hiếm, cần nhiều máy | CAPTCHA, hoặc làm chậm dần thay vì khóa hẳn |
| Sau Nginx (Tuần 4), IP thấy được là IP của Nginx | Mọi người dùng chung một bộ đếm IP | Bật `server.forward-headers-strategy=native` |
| Đăng ký báo "Email is already registered" | Có thể dò email nào đã có tài khoản | Đánh đổi chấp nhận được vì trải nghiệm người dùng tốt hơn |
| Upload: file mới đã lưu nhưng DB commit lỗi | Một file "mồ côi" trên ổ đĩa | Job dọn dẹp định kỳ (hiếm, chưa cần) |
| Job chạy trên **mọi** server nếu có nhiều instance | Hiện an toàn vì UPDATE idempotent | ShedLock nếu có job chỉ được chạy một lần |
| Email mất nếu app tắt đúng lúc đang gửi | Hiếm | Outbox pattern hoặc hàng đợi (SQS) |
| Image Docker khoảng 610 MB | Pull chậm hơn | Base image `alpine` hoặc `jlink` |

---

## 15. Thuật ngữ

| Thuật ngữ | Nghĩa |
|---|---|
| **DTO** | Object chỉ dùng để nhận hoặc trả dữ liệu qua API, tách khỏi entity |
| **Entity** | Class Java ánh xạ một bảng DB (`@Entity`) |
| **Transaction** | Nhóm thao tác DB "tất cả hoặc không có gì". Lỗi giữa chừng thì rollback toàn bộ |
| **Dirty checking** | Hibernate tự phát hiện field đã đổi và sinh `UPDATE` khi transaction kết thúc |
| **Pessimistic lock** | Khóa trước, người khác phải chờ (`SELECT ... FOR UPDATE`) |
| **Optimistic lock** | Không khóa. Khi ghi thì so `version`, khác thì báo lỗi (`@Version`) |
| **Exclusion constraint** | Ràng buộc PostgreSQL: không cho 2 dòng thỏa một điều kiện cùng lúc (ở đây là trùng giờ) |
| **N+1 query** | Lấy N dòng rồi mỗi dòng lại query thêm. Sửa bằng `@EntityGraph` hoặc join |
| **Soft delete** | "Xóa" bằng cờ `active = false` thay vì xóa dòng |
| **JWT** | Token gồm `header.payload.chữ_ký`. Ai cũng đọc được nội dung, nhưng không sửa được nếu không có khóa |
| **Stateless** | Server không lưu phiên đăng nhập. Mỗi request tự mang token |
| **CSRF** | Kiểu tấn công lợi dụng việc trình duyệt tự gửi cookie. Không áp dụng khi dùng header token |
| **Magic bytes** | Vài byte đầu nhận diện định dạng file (PNG: `89 50 4E 47`) |
| **Path traversal** | Dùng `../` để truy cập file ngoài thư mục cho phép |
| **Flyway migration** | File SQL có đánh số phiên bản, chạy theo thứ tự để dựng và cập nhật schema |
| **Testcontainers** | Thư viện bật container Docker thật (ở đây là Postgres) cho test |
| **Profile** | Bộ cấu hình theo môi trường (`prod`), bật bằng `SPRING_PROFILES_ACTIVE` |
| **Idempotent** | Chạy 1 lần hay nhiều lần cho cùng kết quả |

---

## 16. Bài tập tự kiểm tra

Thử trả lời trước, rồi mở file để kiểm tra lại.

1. Request có token **hết hạn** gọi `GET /api/courts`: kết quả là gì? Vì sao? *(JwtAuthFilter, SecurityConfig)*
2. Vì sao booking `08:00-09:00` và `09:00-10:00` không bị coi là trùng? Chỉ ra **hai chỗ** trong code bảo đảm điều đó. *(existsOverlapping, V2)*
3. Nếu bỏ `@Transactional` khỏi `BookingService.create`, khóa `FOR UPDATE` còn tác dụng không? Vì sao?
4. Vì sao `cancel` trả 404 chứ không phải 403 khi người khác cố hủy booking của bạn?
5. Vì sao `BookingEvent` chứa `String courtName` thay vì cả object `Court`?
6. Câu `UPDATE` trong `cancelPendingCreatedBefore` tăng `version` để làm gì?
7. Đổi `app.booking.zone` thành `UTC` thì client đặt `08:00` sẽ được lưu thành mấy giờ UTC?
8. Viết thêm một test: đặt `21:00-23:00` ở sân đóng cửa lúc `22:00` thì nhận 400. *(BookingServiceTest)*

<details>
<summary>Gợi ý đáp án</summary>

1. **200.** `GET /api/courts/**` là công khai. Token sai thì filter chỉ bỏ qua, request đi tiếp dưới dạng ẩn danh.
2. Query dùng `b.startTime < :end and b.endTime > :start` (bằng nhau thì không thỏa). Constraint dùng `'[)'`.
3. **Không.** Khóa chỉ tồn tại trong một transaction. Không có transaction thì mỗi câu SQL tự commit và nhả khóa ngay.
4. Để không tiết lộ rằng booking có id đó tồn tại, tránh việc dò id.
5. Listener chạy **sau** khi transaction đóng, ở thread khác. Lúc đó entity không còn tải được dữ liệu lazy.
6. Lệnh cập nhật hàng loạt bỏ qua `@Version`. Tự tăng thì admin đang xác nhận đúng lúc đó sẽ nhận 409 thay vì ghi đè lên việc hủy.
7. `08:00 UTC` (thay vì `01:00 UTC` như khi dùng giờ Việt Nam).
8. Tham khảo test `mustBeInsideOpeningHours`.
</details>
