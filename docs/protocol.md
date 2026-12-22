# Giao thức giao tiếp TCP – LAN Device Monitor Pro

Tài liệu này tóm tắt quy ước giao thức TCP giữa **Monitoring Agent** và **Monitoring Server** theo Chương 7 của đặc tả kỹ thuật.

## 1. Quy ước truyền tải & Framing

- **Transport**: TCP (`java.net.Socket` / `java.net.ServerSocket`). Cổng mặc định: `5050`.
- **Encoding**: `UTF-8`.
- **Framing**: Mỗi thông điệp là một chuỗi JSON trên **1 dòng**, kết thúc bằng ký tự newline LF (`\n`).
- **Stream handling**: Bộ đọc TCP phải tích lũy byte cho tới khi gặp `\n` (hỗ trợ cả trường hợp một frame bị tách qua nhiều packet lẫn nhiều frame nằm chung một lần đọc).
- **Giới hạn kích thước frame**: Tối đa **16 KB** (`16384` bytes). Nếu vượt ngưỡng này, đóng kết nối và ghi log cảnh báo.
- **Thư viện JSON**: **Jackson** (`jackson-databind` + `jackson-datatype-jsr310`), không dùng Java Object Serialization.
- **Lưu ý bảo mật đồ án**: Phiên bản 1.0 truyền TCP thuần trong mạng LAN thử nghiệm đáng tin cậy (chưa mã hóa TLS). Không thực thi bất kỳ lệnh điều khiển từ xa nào.

## 2. Cấu trúc chung của thông điệp

Mỗi message bắt buộc có:
- `type`: Loại thông điệp (`REGISTER`, `REGISTER_ACK`, `HEARTBEAT`, `ERROR`, tùy chọn `SERVER_PING`, cùng bộ mở rộng `CHAT_MESSAGE`, `CHAT_HISTORY_REQUEST`, `CHAT_HISTORY`, `CHAT_MESSAGE_ACK`, `RESOURCE_ALERT`).
- `protocolVersion`: Phiên bản giao thức (hiện tại `1`).

## 3. Các loại thông điệp chính

| Type | Hướng | Mục đích |
|---|---|---|
| `REGISTER` | Agent → Server | Đăng ký `agentId` ổn định, `hostname`, `os`, `agentVersion`, `agentTime`, tùy chọn `localIp` (IPv4 card mạng vật lý tự động nhận diện). |
| `REGISTER_ACK` | Server → Agent | Xác nhận đăng ký (`accepted`: `true`/`false`), `serverTime`, `message`. |
| `HEARTBEAT` | Agent → Server | Gửi tín hiệu sống (`agentId`, `agentTime`) kèm `cpuPercent`, `ramUsedBytes`, `ramTotalBytes`, `ramPercent` (hoặc `null` nếu OSHI không đọc được) và tùy chọn `localIp`. |
| `ERROR` | Hai chiều | Thông báo lỗi giao thức có thể xử lý (`code`, `message`). |
| `SERVER_PING` | Server → Agent (tùy chọn) | Kiểm tra session bổ sung nếu cần; heartbeat từ Agent vẫn là cơ chế chính. |
| `CHAT_MESSAGE` | Hai chiều | Tin nhắn văn bản tự do (`messageId`, `agentId`, `sender` = `AGENT`/`SERVER`, `content`, `timestamp`). |
| `CHAT_HISTORY_REQUEST` | Agent → Server | Agent tự động yêu cầu tải lại lịch sử chat `48` giờ của chính mình ngay sau khi kết nối / kết nối lại. |
| `CHAT_HISTORY` | Server → Agent | Danh sách tin nhắn `48` giờ gần nhất gắn đúng `agentId` (`messages`, `reset`), tự chia batch để không vượt quá `16 KB/frame`. |
| `CHAT_MESSAGE_ACK` | Hai chiều | Xác nhận lưu tại Server (`SAVED_AT_SERVER`) hoặc đã chuyển đến Agent (`DELIVERED`). |
| `RESOURCE_ALERT` | Agent → Server | Cảnh báo CPU (`>= 40%`) hoặc RAM (`>= 80%`) duy trì trong `3` lần lấy mẫu liên tiếp (`alertId`, `agentId`, `resourceType`, `currentValue`, `thresholdValue`, `consecutiveSamples`, `triggeredAt`, `message`). |

## 4. Quy tắc nghiệp vụ xử lý thông điệp

1. **Nguồn thời gian (Timeout)**: Server luôn dùng thời điểm Server **nhận được** message hợp lệ để tính `last_seen` và kiểm tra timeout (mặc định `15` giây, heartbeat mặc định `5` giây). `agentTime` chỉ mang tính tham khảo.
2. **Địa chỉ IP**: Agent tự động nhận diện card mạng vật lý có IPv4 Default Gateway để gửi `localIp`. Server ưu tiên `localIp` IPv4 hợp lệ nếu Agent gửi kèm, và fallback về địa chỉ peer trực tiếp từ `Socket.getRemoteSocketAddress()` khi `localIp` vắng mặt.
3. **Thứ tự session**: Chỉ chấp nhận `HEARTBEAT` khi `agentId` khớp với session đã `REGISTER` hợp lệ.
4. **Trùng `agentId`**: Nếu một `agentId` mở kết nối mới hợp lệ trong khi session cũ còn mở, session mới thay thế session cũ; session cũ được đóng an toàn và ghi log.
5. **Validation metric**: Từ chối giá trị CPU/RAM âm, `NaN`, vô hạn hoặc ngoài miền hợp lệ (`0–100` cho phần trăm); có thể bỏ qua metric lỗi nhưng vẫn ghi nhận heartbeat hợp lệ.
