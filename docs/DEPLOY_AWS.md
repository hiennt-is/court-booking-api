# Deploy lên AWS: hướng dẫn từng bước

> Làm lần lượt từ bước 1 đến bước 10, mỗi bước xong mới sang bước sau. Tên các nút trên AWS Console có thể
> lệch đôi chút theo phiên bản giao diện, nhưng **các giá trị cần điền** thì giữ nguyên như dưới đây.
> Region: **Asia Pacific (Singapore) `ap-southeast-1`**. Kiểm tra góc trên bên phải của console trước mỗi bước.

## Kiến trúc

```
                    Internet
                       │ HTTPS 443 (HTTP 80 chuyển hướng sang 443)
              ┌────────▼─────────────────────────── EC2 t3.micro (Amazon Linux 2023) ───┐
              │  nginx (Let's Encrypt)  ──8080──►  app (Spring Boot, image từ GHCR)     │
              │                                       │            │                    │
              │  IAM Role: đọc SSM, ghi S3            │            │                    │
              └───────────────────────────────────────┼────────────┼────────────────────┘
                                         5432, chỉ    │            │ HTTPS (theo IAM role)
                                         từ SG EC2    ▼            ▼
                                  RDS PostgreSQL (private)    S3 bucket (private, presigned URL)

  GitHub Actions ──OIDC──► IAM role deploy ──SSM Run Command──► EC2 chạy deploy.sh
  (không mở port SSH, không lưu AWS access key ở bất kỳ đâu)
```

**Chi phí ước tính:** khoảng $30/tháng, trừ vào credit. Xem mục [Chi phí](#chi-phí-và-dọn-dẹp).

## Giá trị bạn sẽ ghi lại

Tạo một file ghi chú **ở máy bạn, KHÔNG commit** để lưu các giá trị này khi làm:

| Tên | Ví dụ | Lấy ở bước |
|---|---|---|
| `ACCOUNT_ID` | `123456789012` | Góc phải trên của console |
| `BUCKET` | `court-booking-images-hien2026` | 1 |
| RDS endpoint | `court-booking-db.xxxx.ap-southeast-1.rds.amazonaws.com` | 3 |
| `INSTANCE_ID` | `i-0abc...` | 6 |
| Elastic IP | `13.250.x.x` | 6 |
| `DOMAIN` | `courtbooking-hien.duckdns.org` | 7 |

---

## Bước 1: S3 bucket (lưu ảnh sân)

**S3** → **Create bucket**
- **Bucket name:** `court-booking-images-<chuỗi riêng của bạn>`. Tên bucket là duy nhất trên toàn thế giới.
- **Region:** ap-southeast-1
- **Block all public access:** ✅ **giữ bật**. Ảnh được phát qua presigned URL, nên bucket không bao giờ cần công khai.
- Các mục khác giữ mặc định (mã hóa SSE-S3, không bật versioning) → **Create bucket**.

## Bước 2: Security Groups (tường lửa)

**EC2** → **Security Groups** → **Create security group**, tạo 2 nhóm trong **default VPC**:

**a) `court-booking-ec2-sg`**: Inbound rules:

| Type | Port | Source | Lý do |
|---|---|---|---|
| HTTP | 80 | `0.0.0.0/0` | Let's Encrypt và chuyển hướng sang HTTPS |
| HTTPS | 443 | `0.0.0.0/0` | Người dùng |

> **Không mở port 22 (SSH).** Bạn vào server bằng **Session Manager** (bước 6), còn GitHub deploy qua **SSM**.
> Server không có cổng quản trị nào lộ ra Internet.

**b) `court-booking-rds-sg`**: Inbound rules:

| Type | Port | Source |
|---|---|---|
| PostgreSQL | 5432 | **Custom → chọn `court-booking-ec2-sg`** (chọn security group, KHÔNG nhập IP) |

Chỉ server của app mới kết nối được tới database.

## Bước 3: RDS PostgreSQL

**RDS** → **Create database**
- **Standard create** · Engine **PostgreSQL**, phiên bản 17.x
- **Templates:** **Free tier** (nếu có), hoặc **Dev/Test**
- **DB instance identifier:** `court-booking-db`
- **Master username:** `court_admin` · **Credentials management:** *Self managed*, đặt mật khẩu mạnh.
  ⚠️ Mật khẩu **không chứa dấu nháy đơn `'`**. Lưu mật khẩu này lại.
- **Instance class:** `db.t4g.micro` · **Single-AZ** (không dùng Multi-AZ, vì tốn gấp đôi)
- **Storage:** gp3, **20 GiB**, **tắt** *Storage autoscaling*
- **Connectivity:** default VPC · **Public access: No** · VPC security group: chọn `court-booking-rds-sg`, **bỏ** `default`
- **Additional configuration:** **Initial database name: `court_booking`** (quên mục này thì app không tìm thấy DB) ·
  Backup retention 1 ngày · tắt Performance Insights và Enhanced Monitoring (đỡ tốn chi phí)
- **Create database**. Chờ khoảng 10 phút đến khi **Status = Available**, rồi copy **Endpoint**.

> RDS PostgreSQL bắt buộc kết nối SSL, nên URL dùng `sslmode=require`.
> Flyway sẽ tự tạo bảng và extension `btree_gist` khi app khởi động lần đầu (tài khoản master có đủ quyền).

## Bước 4: IAM Role cho EC2

**IAM** → **Roles** → **Create role**
- **Trusted entity:** AWS service → **EC2**
- **Permissions:** tick **`AmazonSSMManagedInstanceCore`**. Policy này cho phép Session Manager và SSM Run Command hoạt động.
- **Role name:** `court-booking-ec2-role` → **Create role**
- Mở role vừa tạo → **Add permissions** → **Create inline policy** → tab **JSON**, dán đoạn dưới (thay `<BUCKET>` và `<ACCOUNT_ID>`) → đặt tên `court-booking-app`:

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "CourtImages",
      "Effect": "Allow",
      "Action": ["s3:PutObject", "s3:GetObject", "s3:DeleteObject"],
      "Resource": "arn:aws:s3:::<BUCKET>/courts/*"
    },
    {
      "Sid": "AppConfig",
      "Effect": "Allow",
      "Action": "ssm:GetParametersByPath",
      "Resource": [
        "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/court-booking/prod",
        "arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:parameter/court-booking/prod/*"
      ]
    }
  ]
}
```

**Quyền tối thiểu (least privilege):** app chỉ ghi, đọc, xóa được trong thư mục `courts/` của đúng một bucket, và chỉ đọc
được cấu hình của chính nó. Không có quyền nào thừa.

## Bước 5: Cấu hình và secret trong SSM Parameter Store

**Systems Manager** → **Parameter Store** → **Create parameter**, tạo lần lượt các tham số sau
(Tier: Standard; cột Type quyết định có mã hóa hay không):

| Name | Type | Giá trị |
|---|---|---|
| `/court-booking/prod/DB_URL` | String | `jdbc:postgresql://<RDS endpoint>:5432/court_booking?sslmode=require` |
| `/court-booking/prod/DB_USERNAME` | String | `court_admin` |
| `/court-booking/prod/DB_PASSWORD` | **SecureString** | Mật khẩu RDS ở bước 3 |
| `/court-booking/prod/JWT_SECRET` | **SecureString** | Chuỗi ngẫu nhiên, tạo bằng lệnh bên dưới |
| `/court-booking/prod/ADMIN_EMAIL` | String | Email admin của app |
| `/court-booking/prod/ADMIN_PASSWORD` | **SecureString** | Mật khẩu admin mạnh, **không phải** `Admin@123` |
| `/court-booking/prod/S3_BUCKET` | String | Tên bucket ở bước 1 |
| `/court-booking/prod/DOMAIN` | String | Tên miền ở bước 7 (tạo tham số này sau cũng được) |
| `/court-booking/prod/CERT_EMAIL` | String | Email nhận thông báo từ Let's Encrypt |

Tạo `JWT_SECRET` bằng Git Bash trên máy bạn: `openssl rand -base64 48`

> Không giá trị nào có dấu nháy đơn `'`. Script `load-env-from-ssm.sh` sẽ dừng và báo lỗi nếu gặp.
> SecureString được mã hóa bằng KMS. Chỉ role của EC2 đọc và giải mã được, và chúng không bao giờ nằm trong Git.

## Bước 6: EC2 và Elastic IP

**EC2** → **Launch instance**
- **Name:** `court-booking-server`
- **AMI:** **Amazon Linux 2023** (64-bit **x86**). Image Docker được build cho x86, nên **không chọn ARM/Graviton**.
- **Instance type:** `t3.micro`
- **Key pair:** **Proceed without a key pair**. Ta dùng Session Manager thay cho SSH.
- **Network settings:** default VPC · Auto-assign public IP: Enable · **Select existing security group** → `court-booking-ec2-sg`
- **Storage:** 20 GiB gp3
- **Advanced details:** **IAM instance profile** → `court-booking-ec2-role` · **Metadata version: V2 only (token required)**
- **Launch instance**. Ghi lại **Instance ID**.

**Elastic IP:** **EC2** → **Elastic IPs** → **Allocate** → chọn IP vừa cấp → **Associate** với `court-booking-server`.
Nếu không dùng Elastic IP, IP của server sẽ đổi mỗi lần stop và start, và tên miền sẽ trỏ sai chỗ.

**Vào server:** chọn instance → **Connect** → tab **Session Manager** → **Connect**. Nếu nút bị mờ, chờ 2 đến 5 phút
để SSM agent đăng ký. Trong cửa sổ terminal, chạy:

```bash
sudo dnf install -y git
sudo -iu ec2-user git clone https://github.com/hiennt-is/court-booking-api.git
sudo bash /home/ec2-user/court-booking-api/deploy/scripts/setup-ec2.sh

# Chuyển sang ec2-user (shell mới để có quyền dùng docker) và thử đọc cấu hình
sudo -iu ec2-user
cd ~/court-booking-api
deploy/scripts/load-env-from-ssm.sh      # phải in ra: "Wrote N settings to deploy/.env ..."
```

## Bước 7: Tên miền miễn phí (DuckDNS)

1. Vào **https://www.duckdns.org**, đăng nhập bằng GitHub.
2. Tạo subdomain, ví dụ `courtbooking-hien` → ô **current ip** điền **Elastic IP** → **update ip**.
3. Kiểm tra từ máy bạn: `nslookup courtbooking-hien.duckdns.org`. Kết quả phải là Elastic IP.
4. Tạo (hoặc sửa) tham số SSM `/court-booking/prod/DOMAIN` = `courtbooking-hien.duckdns.org`.

## Bước 8: Chứng chỉ HTTPS

Trên server, với user `ec2-user`, trong thư mục `~/court-booking-api`:
```bash
deploy/scripts/load-env-from-ssm.sh
deploy/scripts/obtain-cert.sh            # phải in ra: "Certificate ready for ..."
```
Chứng chỉ có hạn 90 ngày. Timer `certbot-renew` (do `setup-ec2.sh` cài) sẽ **tự gia hạn**. Kiểm tra bằng:
`systemctl list-timers certbot-renew.timer`

## Bước 9: Image và deploy lần đầu

1. Push code lên nhánh `main`. Tab **Actions** trên GitHub sẽ chạy **Test**, rồi **Build and push image**.
2. Lần đầu tiên, package image mặc định ở chế độ **private**. Vào GitHub → avatar → **Your profile** → tab **Packages**
   → `court-booking-api` → **Package settings** → **Change visibility** → **Public**. EC2 cần pull được image mà không phải đăng nhập.
3. Trên server:
   ```bash
   deploy/scripts/deploy.sh latest         # phải in ra: "==> latest is UP"
   ```
4. Mở `https://<DOMAIN>/swagger-ui.html` và `https://<DOMAIN>/actuator/health`. Đăng nhập Swagger bằng ADMIN ở bước 5.

## Bước 10: CI/CD tự động deploy

**a) Cho phép GitHub đăng nhập AWS bằng OIDC** (không cần access key):
**IAM** → **Identity providers** → **Add provider** → **OpenID Connect**
- Provider URL: `https://token.actions.githubusercontent.com` · Audience: `sts.amazonaws.com`

**b) Tạo role deploy:** **IAM** → **Roles** → **Create role** → **Web identity** → provider ở trên, audience `sts.amazonaws.com`
→ GitHub organization: `hiennt-is` · repository: `court-booking-api` · branch: `main` → tên `court-booking-github-deploy`
→ sau khi tạo, thêm **inline policy** (thay `<ACCOUNT_ID>` và `<INSTANCE_ID>`):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": "ssm:SendCommand",
      "Resource": [
        "arn:aws:ec2:ap-southeast-1:<ACCOUNT_ID>:instance/<INSTANCE_ID>",
        "arn:aws:ssm:ap-southeast-1::document/AWS-RunShellScript"
      ]
    },
    { "Effect": "Allow", "Action": "ssm:GetCommandInvocation", "Resource": "*" }
  ]
}
```
Kiểm tra tab **Trust relationships**: điều kiện `token.actions.githubusercontent.com:sub` phải là
`repo:hiennt-is/court-booking-api:ref:refs/heads/main`. Chỉ nhánh `main` của đúng repo này mới được dùng role.

**c) GitHub** → repo → **Settings** → **Secrets and variables** → **Actions**:

| Loại | Tên | Giá trị |
|---|---|---|
| Secret | `AWS_DEPLOY_ROLE_ARN` | ARN của role `court-booking-github-deploy` |
| Variable | `AWS_REGION` | `ap-southeast-1` |
| Variable | `EC2_INSTANCE_ID` | `i-...` |
| Variable | `DOMAIN` | `courtbooking-hien.duckdns.org` |
| Variable | `DEPLOY_ENABLED` | `true` |

Từ giờ, mỗi lần push lên `main`: chạy test → build image → **deploy** → smoke test `https://<DOMAIN>/actuator/health`.

> Nếu tài khoản của bạn **không có** mục *Identity providers* trong IAM (có thể bị giới hạn ở kiểu tài khoản
> Builder ID / Organization), hãy báo mình. Khi đó vẫn deploy tay được bằng `deploy.sh` qua Session Manager.

---

## Kiểm tra sau khi deploy

- [ ] `https://<DOMAIN>/actuator/health` trả `{"status":"UP"}`, và `http://` tự chuyển sang `https://`
- [ ] Đăng nhập admin, tạo sân, **upload ảnh**: `imageUrl` là link `https://<bucket>.s3...amazonaws.com/...X-Amz-Signature=...`, mở được trong 15 phút
- [ ] S3 console có object trong `courts/<id>/`
- [ ] Đặt sân hai lần cùng một slot: lần thứ hai nhận 409
- [ ] Từ máy bạn, `<RDS endpoint>:5432` **không kết nối được** (DB không công khai)
- [ ] Push một commit nhỏ, tab Actions chạy đủ 3 job và đều xanh

## Chi phí và dọn dẹp

| Tài nguyên | Ước tính/tháng |
|---|---|
| EC2 t3.micro + 20 GB gp3 | ~$11 |
| RDS db.t4g.micro + 20 GB | ~$15 |
| Public IPv4 (Elastic IP) | ~$3.6 |
| S3, SSM, data transfer | ~$1 |

- **Budget $40/tháng** có email cảnh báo (đã tạo ở bước bảo vệ tài khoản).
- **Tạm dừng khi không dùng:** stop EC2 thì không tính tiền giờ chạy, nhưng EBS và Elastic IP vẫn tính.
  Stop RDS được tối đa **7 ngày**, sau đó AWS **tự khởi động lại**.
- **Dọn hết khi kết thúc** (Free plan hết hạn sau 6 tháng). Xóa theo thứ tự: EC2 → **Release** Elastic IP → RDS (bỏ final snapshot nếu
  không cần) → làm rỗng rồi xóa S3 bucket → SSM parameters → các IAM role → OIDC provider → security groups.
