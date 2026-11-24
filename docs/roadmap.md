# Roadmap sau MVP

Ghi ngày 2026-11-21, so sánh `Event_Ticket_Booking_SpringBoot_Blueprint.docx` với code tại commit `c9eb112`. MVP đã chốt ([#1](https://github.com/BuiTranTien/ticket-booking/issues/1), [#11](https://github.com/BuiTranTien/ticket-booking/issues/11)) đã xong; danh sách dưới đây là phần blueprint còn thiếu, xếp theo thứ tự nên làm.

Nhiều việc ở đây **mở rộng phạm vi** mà [tech-stack](tech-stack.md) và các ADR đã chốt là ngoài MVP. Mỗi việc ghi rõ ADR hoặc mục Glossary cần mở lại trước khi code; quyết định mới ghi thành ADR mới thay vì sửa ngầm.

**Giai đoạn 1 đã được chốt ngày 2026-11-23** ([GLOSSARY](../GLOSSARY.md), ADR [0006](adr/0006-accounts-with-one-role.md)–[0009](adr/0009-event-image-storage.md), [tech-stack](tech-stack.md#post-mvp-additions)). Khi mô tả dưới đây khác với các tài liệu đó, tài liệu đó thắng.

Ước tính hiện tại: khoảng 65–70% cột "MVP bắt buộc" của blueprint; phần lõi P0 (Hold, chống double-booking, transaction, concurrency test) khoảng 90%.

## Giai đoạn 1 — Lấp phần MVP của blueprint còn thiếu

### 1. Làm giàu Catalogue: thông tin Event/Venue và tìm kiếm

- Migration V7: `event.description`, `event.genre` (Concert / Theatre / Sports / Conference / Other; không gọi là category vì từ đó dành cho ghế), `event.image_url`, `event.status` (chỉ DRAFT / PUBLISHED; "Past" suy ra từ giờ kết thúc Show cuối, không có CANCELLED — ADR 0007); `venue.address`, `venue.city`.
- Ảnh: ảnh seed đóng gói trong frontend; Organizer upload qua backend (JPEG/PNG/WebP, tối đa 5 MB) vào image store cục bộ, hoặc Cloudinary khi có `CLOUDINARY_URL` (ADR 0009). Phần upload làm cùng việc 4.
- Seed: Venue tên thật ở Hà Nội và TP.HCM, khoảng 6 Event phủ mọi Genre (một Draft); Event 1, Event 2 và 4 Show giữ nguyên lịch và giá (ghi chú trong ADR 0001).
- `GET /api/events` lọc phía server theo từ khoá (ILIKE tên + mô tả), Genre, city, khoảng ngày theo múi giờ Venue; chỉ Event Published còn Show chưa kết thúc; có phân trang. Show của Draft Event trả Not Found.
- UI: ảnh, mô tả, ô tìm kiếm và bộ lọc Genre, city, ngày trên trang danh sách.
- Test: filter, Event chưa publish không hiện ra.
- Là điều kiện cho việc 4.

### 2. Lịch sử Order của Customer

- `GET /api/orders` (blueprint gọi là `/api/orders/me`): mọi Order của Customer ở mọi trạng thái, mới nhất trước, có phân trang và lọc tuỳ chọn theo trạng thái.
- Migration: `customer_order.paid_at`, `cancelled_at`; index `customer_order (customer_id, created_at)`.
- UI: trang "My orders" liên kết từ header, mỗi Order dẫn tới màn hình Order hoặc Tickets.
- Test: chỉ thấy Order của chính mình (dùng `OwnershipIsolation`).

### 3. Đăng ký tài khoản

- `POST /api/auth/register` với Bean Validation (email, mật khẩu tối thiểu 8 ký tự, họ tên); email trùng trả 409; luôn tạo Customer; không xác minh email, không quên mật khẩu.
- Đổi mật khẩu cho mọi Account; đổi xong thu hồi các Session khác.
- Migration: `customer` → `account` (thêm `role`, `full_name`, `created_at`, `locked_at`), `customer_session` → `account_session`; giữ tên cột `customer_id` (ADR 0006).
- UI: trang đăng ký, đăng nhập luôn sau khi đăng ký.
- Đã chốt trong ADR 0006 (thay phần phạm vi của ADR 0002).

### 4. RBAC và Organizer

- Mỗi Account đúng một Role (Customer / Organizer / Admin), không đổi Role; chỉ Customer đặt vé, Organizer/Admin gọi API đặt vé nhận 403 (ADR 0006). `event.organizer_id`. Seed hai Organizer (mỗi người một Event) và một Admin.
- Spring Security: phân quyền theo role ở endpoint và method; Organizer chỉ sửa Event của mình (ownership check như ADR 0002).
- Endpoint Organizer: tạo/sửa Event, publish/unpublish, tạo Show cho một Venue với giá theo category — tạo ShowSeat cho mọi Seat đúng như ADR 0001 —, xem Order và doanh thu của Event mình.
- Đã chốt (ADR 0007): sửa hoặc xoá Show chỉ trước Hold đầu tiên; Event không bị xoá, không có trạng thái huỷ; publish cần tên, mô tả, Genre và một Show chưa bắt đầu; unpublish chỉ chặn Hold mới; Organizer xem trước Draft Event của mình. Doanh thu = tổng Paid Order theo từng Show, kèm vé đã bán / sức chứa, không lộ danh tính Customer.
- UI: Organizer dashboard (Event, Show, doanh số).
- Test: Customer gọi endpoint Organizer bị 403; Organizer A không sửa được Event của B; tạo Show sinh đủ ShowSeat; Show chồng giờ tại cùng Venue bị từ chối.
- **Mở lại tech-stack** (organizer ngoài MVP), Glossary (Customer, Event), có thể ADR 0001 (giá cố định sau khi tạo Show).

### 5. Admin dashboard cơ bản

- `GET /api/admin/dashboard`: số Order theo trạng thái, doanh thu, số vé đã bán theo Show.
- Thêm số Account theo Role và số Order Confirmation bị Failed.
- Quản lý tài khoản: tạo Organizer (mật khẩu tạm), khoá / mở khoá mọi Account trừ Admin; không đổi Role, không moderation Event (ADR 0006).
- Audit log: Audit Entry cho mọi thay đổi của Organizer và Admin, ghi trong cùng transaction, chỉ thêm; chỉ Admin xem, lọc theo người làm và hành động.
- Cần việc 4.

### 6. Email xác nhận

- Gửi email khi Order được trả tiền, kèm Ticket reference và link "My tickets" (không gửi Ticket code).
- Dev/demo: thêm Mailpit vào `compose.yaml` để xem email tại chỗ.
- Gửi qua outbox ghi trong transaction thanh toán; job nền chỉ gửi sau commit, thử lại tối đa 5 lần rồi đánh dấu Failed (ADR 0008).
- Test: thanh toán thành công gửi đúng một email; xác nhận lặp lại không gửi thêm.
- **Mở lại tech-stack** (email ngoài MVP).

## Giai đoạn 2 — Hoàn thiện để demo và đưa vào CV

### 7. README và tài liệu kiến trúc

- ERD (Mermaid) cho toàn bộ schema.
- Sơ đồ kiến trúc: browser → nginx → Spring Boot → PostgreSQL.
- Mục business rules và trade-off: pessimistic vs optimistic locking, vì sao PostgreSQL là source of truth, transaction boundary, vì sao snapshot giá vào Order, idempotency khi xác nhận thanh toán. Phần lớn đã có trong ADR, chỉ cần tóm tắt và dẫn link.
- Ảnh chụp màn hình các bước chính.

### 8. Deploy và video demo

- Deploy backend + frontend + PostgreSQL lên một dịch vụ rẻ; bật HTTPS và `ticket-booking.auth.secure-cookie=true`.
- Secrets qua biến môi trường, không commit.
- Quay video ngắn theo [kịch bản demo](demo.md).
- **Mở lại tech-stack** (deploy public ngoài MVP).

### 9. Rate limit (bonus)

- Giới hạn số lần gọi `/api/auth/sign-in` và `POST /api/holds` theo IP/tài khoản.

### 10. Benchmark cho CV

- Đo số request đồng thời mà race test chịu được và thời gian phản hồi của Hold; thay mô tả chung trên CV bằng số liệu thật.

## Giai đoạn 3 — Nâng cấp (P2 trở lên)

### 11. Redis

- Cache seat map / tình trạng ghế cho Show đông người xem; có thể dùng `SET NX EX` làm lớp chặn sớm trước khi vào PostgreSQL.
- PostgreSQL vẫn quyết định cuối cùng; test chứng minh Redis chết thì không bán trùng ghế.
- Thêm Redis vào Compose và Testcontainers.

### 12. Kafka

- Phát sự kiện `OrderCreated`, `PaymentCompleted`, `PaymentFailed`, `TicketIssued`, `EventCancelled`; chuyển gửi email (việc 6) sang consumer.
- Dùng outbox pattern để không mất sự kiện khi commit.

### 13. Các tính năng "nâng cấp sau" khác trong blueprint

- Check-in scanner cho Ticket (**mở lại** mục Ticket trong Glossary: hiện không có trạng thái "used").
- Refund workflow (**mở lại** Paid Order: hiện không được huỷ hay hoàn tiền).
- Google login (OAuth2), nhiều quy tắc giá, dynamic pricing, full-text search.
- Microservices / Kubernetes: chỉ khi lõi đã ổn định, đúng như blueprint khuyên.

## Lưu ý cho CV

Chưa dùng các bullet sau của blueprint cho tới khi việc tương ứng xong: "role-based authorization for customers, organizers and administrators" (việc 4–5), "temporary seat holds with Redis TTL" (việc 11). Hold hiện hết hạn theo deadline trong PostgreSQL, không dùng Redis.
