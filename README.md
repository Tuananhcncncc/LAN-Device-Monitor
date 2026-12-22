# LAN Device Monitor Pro

Ứng dụng desktop Java (Server–Agent) dùng để giám sát trạng thái Online/Offline, tài nguyên CPU/RAM, cảnh báo vượt ngưỡng và trao đổi Chat hai chiều với các máy tính trong mạng LAN qua giao thức TCP.

> **Trạng thái hiện tại**: Hoàn thành toàn bộ **Giai đoạn 0–8** cùng các bản mở rộng: tự động nhận diện card mạng vật lý IPv4 + Default Gateway, **Chat hai chiều Server ↔ từng Agent (lưu lịch sử 48 giờ)** và **cảnh báo tài nguyên CPU >= 40% / RAM >= 80%**.

---

## 1. Công nghệ & ràng buộc kiến trúc

- **Ngôn ngữ & Build**: Java 21 LTS (`maven.compiler.release=21`), Apache Maven (`3.10.0` đã kiểm tra), phát triển trên IntelliJ IDEA.
- **Giao diện**: JavaFX 21 (`javafx-controls`) + JavaFX CSS + JavaFX Charts cho cả Server và Agent.
- **Mạng LAN**: `java.net.Socket` / `java.net.ServerSocket`, giao thức TCP sử dụng JSON UTF-8 phân tách bằng LF (`\n`), tối đa `16 KB/frame`, thư viện JSON thống nhất là **Jackson** (`jackson-databind`).
- **Cơ sở dữ liệu**: SQLite (`sqlite-jdbc`) đặt tại `data/lan_monitor.db` — **chỉ Server truy cập**.
- **Thông số hệ thống**: OSHI (`oshi-core` `6.6.5`) lấy CPU/RAM tại Agent (trả `N/A` nếu không khả dụng, không tạo số liệu giả) và dò Default Gateway IPv4.
- **Logging & Test**: SLF4J + Logback, JUnit 5.

---

## 2. Cấu trúc dự án

```text
lan-device-monitor-pro/
├── pom.xml
├── README.md
├── HUONG_DAN_SU_DUNG.md                    # Hướng dẫn sử dụng đầy đủ Server & Agent
├── docs/
│   └── protocol.md                         # Đặc tả giao thức TCP JSON
├── data/                                   # Dữ liệu runtime (SQLite DB không commit)
└── src/
    ├── main/
    │   ├── java/com/landevicemonitor/
    │   │   ├── common/
    │   │   │   ├── protocol/               # JSON frame, message DTO, Jackson codec, validator
    │   │   │   ├── model/                  # Device, Event, MetricSample, ChatMessage, ResourceAlert
    │   │   │   └── util/                   # AppConstants, NetworkUtils, MetricFormatUtils, TimeFormatUtils
    │   │   ├── server/
    │   │   │   ├── ServerApp.java / ServerFxApplication.java
    │   │   │   ├── network/                # TcpServer, AgentSession, AgentSessionInfo
    │   │   │   ├── service/                # DeviceMonitorService, ChatService, MonitorPersistenceService, CsvExportService
    │   │   │   ├── repository/             # DatabaseInitializer & Device/Event/Metric/Settings/ChatRepository
    │   │   │   └── controller/             # Dashboard, Devices, Chat, Events, Statistics, Settings, About, Detail
    │   │   ├── agent/
    │   │   │   ├── AgentApp.java / AgentFxApplication.java
    │   │   │   ├── network/                # AgentTcpClient, ReconnectBackoffPolicy
    │   │   │   ├── service/                # OshiMetricsCollector, ResourceAlertTracker, AgentConfigStore
    │   │   │   └── controller/             # AgentSettingsDialog
    │   │   └── ui/
    │   │       ├── components/             # AppWindowUtils, ChatUiHelper
    │   │       └── theme/                  # ThemeManager
    │   └── resources/
    │       ├── css/theme.css
    │       └── logback.xml
    └── test/
        └── java/com/landevicemonitor/      # Unit & Integration Tests (57 tests)
```

---

## 3. Các giai đoạn & tính năng đã hoàn thành

- [x] **Giai đoạn 0**: Khảo sát môi trường, tạo `pom.xml` (`release=21`, Jackson), `.gitignore`, `docs/protocol.md` và `README.md`.
- [x] **Giai đoạn 1**: Cấu trúc package nền, JavaFX CSS theme chung (`css/theme.css`), `logback.xml`, `ServerApp` và `AgentApp` + JUnit 5 test.
- [x] **Giai đoạn 2**: Protocol DTO (Jackson), JSON newline framing (≤ 16 KB), TCP Server đa kết nối & Agent `REGISTER`/`REGISTER_ACK`.
- [x] **Giai đoạn 3**: Heartbeat (`5s`), timeout (`15s`), máy trạng thái `ONLINE`/`OFFLINE`/`UNKNOWN`, chống event lặp, Agent reconnect backoff (`3, 5, 10, 15, max 30s`).
- [x] **Giai đoạn 4**: SQLite schema (`devices`, `events`, `metrics`, `settings`), Repository/DAO (`PreparedStatement`, transaction, WAL), tuần tự hóa ghi và khôi phục trạng thái sau khi restart Server.
- [x] **Giai đoạn 5**: Tích hợp OSHI CPU/RAM trên Agent (delta tick, xử lý `null`/`N/A`) và lưu bảng `metrics` theo chu kỳ `30s` tại Server.
- [x] **Giai đoạn 6**: Hoàn thiện giao diện Server (`Dashboard`, `Devices`, `Device Detail` dialog, `Events`, `Statistics`, `Settings`, `About`, Notification panel & JavaFX Charts dùng dữ liệu SQLite).
- [x] **Giai đoạn 7**: Hoàn thiện giao diện Agent (`Connect`/`Disconnect`, `Settings` + `Test Connection`, trạng thái `Connecting`/`Connected`/`Disconnected`/`Reconnecting`/`Error`, `Exit` an toàn).
- [x] **Giai đoạn 8**: Xuất CSV (UTF-8 BOM cho Excel tiếng Việt), kiểm thử tích hợp đa Agent & kịch bản lỗi, đóng gói runnable JAR và hướng dẫn demo LAN.
- [x] **Mở rộng – Tự động nhận diện IPv4**: Agent tự động chọn card mạng vật lý đang `up` có IPv4 Default Gateway (loại bỏ loopback, APIPA `169.254.x.x` và card ảo VirtualBox/VMware/Docker/WSL/Hyper-V), hiển thị chỉ đọc và tự cập nhật khi kết nối mạng thay đổi.
- [x] **Mở rộng – Chat hai chiều & Lưu trữ 48 giờ**: Chat văn bản tự do Server ↔ từng Agent trên cùng kết nối TCP (`CHAT_MESSAGE`, `CHAT_HISTORY_REQUEST`, `CHAT_HISTORY`, `CHAT_MESSAGE_ACK`), lưu tập trung trong bảng SQLite `chat_messages`, tự dọn tin cũ hơn `48` giờ khi khởi động và định kỳ mỗi giờ.
- [x] **Mở rộng – Cảnh báo tài nguyên CPU/RAM**: Tự động cảnh báo khi **CPU >= 40%** hoặc **RAM >= 80%** trong **3 lần lấy mẫu liên tiếp**; Agent luôn hiển thị cảnh báo cục bộ kể cả khi mất kết nối Server, đồng thời gửi `RESOURCE_ALERT` lên Server (chống gửi lặp cho đến khi tài nguyên hạ dưới ngưỡng).

---

## 4. Hướng dẫn build & chạy (Terminal và IntelliJ IDEA)

### Build, test và đóng gói JAR (Terminal)

```bash
# Chạy toàn bộ unit & integration test
mvn clean test

# Đóng gói 2 file runnable JAR tại target/
mvn -o clean package
```

> Lưu ý trên Windows: nếu Maven gặp lỗi phân giải tên miền qua IPv6 (`No such host is known (repo.maven.apache.org)`), chạy kèm cờ IPv4:
> ```bash
> mvn "-Djava.net.preferIPv4Stack=true" clean package
> ```

### Chạy ServerApp và AgentApp

- **Từ file JAR đóng gói** (khuyến nghị khi triển khai nhiều máy):
  ```bash
  java -jar target/lan-device-monitor-pro-server.jar
  java -jar target/lan-device-monitor-pro-agent.jar
  ```
- **Từ Maven (`javafx:run`)**:
  - **Monitoring Server** (mặc định lưu SQLite tại `data/lan_monitor.db`):
    ```bash
    mvn javafx:run
    ```
    *(Chỉ định DB khác: `mvn javafx:run "-Djavafx.args=--db=data/test_monitor.db"`)*
  - **Monitoring Agent**:
    ```bash
    mvn javafx:run "-Djavafx.mainClass=com.landevicemonitor.agent.AgentApp"
    ```
    *(Chạy thêm Agent thử nghiệm trên cùng máy với `agentId` riêng: `mvn javafx:run "-Djavafx.mainClass=com.landevicemonitor.agent.AgentApp" "-Djavafx.args=--config=data/agent2.properties"`)*

### Cơ chế cốt lõi & Tính năng mở rộng

- **Nhận diện card mạng tự động (`NetworkUtils`)**: Agent tự quét card mạng đang hoạt động (`isUp()`), loại trừ card ảo/loopback và ưu tiên card vật lý nắm IPv4 Default Gateway; hiển thị chỉ đọc tên card mạng + IPv4 trên thẻ *Thông tin thiết bị cục bộ* và gửi đồng bộ trong `REGISTER`/`HEARTBEAT`.
- **Heartbeat / Timeout / Reconnect**: Agent gửi `HEARTBEAT` mỗi `5s`; Server đánh dấu `OFFLINE` nếu quá `15s` (chỉ ghi `1` sự kiện `DEVICE_OFFLINE`). Khi Server tắt hoặc rớt mạng, Agent tự reconnect theo backoff `3s, 5s, 10s, 15s, 30s`.
- **OSHI CPU/RAM & Lưu Metric 30 giây (`OshiMetricsCollector`)**: Thu thập trên luồng nền, CPU dùng delta tick, RAM tính `(total - available) / total × 100` (trả `N/A` nếu không đọc được), Server ghi lịch sử vào bảng `metrics` tối đa 1 lần mỗi `30s`/thiết bị (`metric.persist.interval.seconds`).
- **Chat hai chiều & 48 giờ (`ChatPane` & `ChatService`)**: Sidebar Server có mục **Chat** (bên trái chọn Agent, bên phải khung hội thoại riêng). Agent có khu vực **Trao đổi với Monitoring Server** ở cửa sổ chính, tự tải lại lịch sử 48h mỗi khi kết nối/reconnect; tin cũ hơn 48h tự động bị xóa.
- **Cảnh báo CPU/RAM (`ResourceAlertTracker`)**: Phát cảnh báo khi `CPU >= 40%` hoặc `RAM >= 80%` liên tiếp trong `3` lần đo, chống lặp khi mức dùng tiếp tục cao và reset khi trở về dưới ngưỡng. Server nhận `RESOURCE_ALERT`, hiển thị Notification/Toast và lưu vào bảng `events`.
- **Xuất CSV (UTF-8 BOM)**: Hỗ trợ tại `Devices → Export CSV`, `Events → Export CSV`, `Statistics → Export Metrics CSV` và `Device Detail → Export CSV`.

### Hướng dẫn Demo nhiều máy trong mạng LAN (Phụ lục A)

1. Trên máy **Server**, chạy `ServerApp` (`lan-device-monitor-pro-server.jar`, `mvn javafx:run` hoặc IntelliJ IDEA). Kiểm tra `Settings` có `Bind Address = 0.0.0.0` và `TCP Port = 5050`, nhấn **Start Server**.
2. Mở Windows Defender Firewall cho cổng TCP `5050` trong mạng LAN riêng (`Private`).
3. Xem IP LAN của máy Server bằng `ipconfig` (ví dụ `192.168.1.10`). **Không dùng `127.0.0.1` trên máy khác**.
4. Trên các máy **Agent**, chạy `AgentApp`, nhập `Server Host/IP = 192.168.1.10`, `Port = 5050` (hoặc cấu hình trong **Settings** và nhấn **Test Connection**) rồi nhấn **Connect**.
5. Quan sát Server hiển thị thiết bị `ONLINE` với IPv4 của card mạng vật lý, CPU%/RAM% thực tế; thử chat hai chiều trong mục **Chat**, thử tải CPU `>= 40%` hoặc RAM `>= 80%` trong 3 chu kỳ để kiểm tra cảnh báo, và thử ngắt kết nối / reconnect Agent để kiểm tra `OFFLINE` -> `DEVICE_RECONNECTED`.
6. Kiểm tra `Device Detail`, `Statistics`, `Events` và **Export CSV** mở bằng Microsoft Excel.

### Chạy test chi tiết

```bash
# Chạy toàn bộ unit & integration test (57 tests)
mvn -o clean test

# Chạy riêng bộ test Chat, Cảnh báo tài nguyên & Nhận diện mạng
mvn -o test -Dtest=ResourceAlertTrackerTest,ChatRepositoryTest,ChatAndAlertEndToEndIntegrationTest,NetworkUtilsTest
```

### Mở và chạy trong IntelliJ IDEA

1. Chọn **File → Open...** và trỏ tới file `pom.xml`.
2. Chờ IntelliJ IDEA import Maven dependencies; trong **Project Structure → Project SDK**, chọn JDK 21 (hoặc JDK 23 tương thích `maven.compiler.release=21`).
3. Chạy trực tiếp hàm `main` của từng ứng dụng:
   - **Server**: `src/main/java/com/landevicemonitor/server/ServerApp.java` → **Run 'ServerApp.main()'**.
   - **Agent**: `src/main/java/com/landevicemonitor/agent/AgentApp.java` → **Run 'AgentApp.main()'**.

---

## 5. Tài liệu liên quan

- [Hướng dẫn sử dụng chi tiết (A–Z)](HUONG_DAN_SU_DUNG.md)
- [Đặc tả giao thức TCP](docs/protocol.md)
- Tài liệu đặc tả gốc: `LAN_Device_Monitor_Pro_Specification (1).docx`
