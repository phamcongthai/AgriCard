# Báo cáo tích hợp AES/RSA — main, 08/12/2026

## Đáp ứng yêu cầu báo cáo lần 2

| Yêu cầu | Phần đã triển khai | Bằng chứng demo |
|---|---|---|
| Lưu và mã hóa thông tin trên thẻ bằng AES | AES-256-GCM chạy trong applet, cả hồ sơ lẫn JPEG; nonce mới mỗi lần ghi, kiểm tra tag trước khi trả plaintext | Admin → Thẻ đã cấp → Kiểm tra AES / RSA: ciphertext thật và thông tin giải mã |
| Xác thực thẻ bằng RSA | Cặp RSA-2048 sinh trong applet; máy chủ giữ public key; ký thử thách mới 32 byte bằng SHA-256 + PKCS#1 v1.5, xác minh trước PIN | Chữ ký thật đọc qua APDU, public key đã đăng ký, kết quả RSA hợp lệ |
| Liên kết với nghiệp vụ | Cấp thẻ/read/kiosk/đổi PIN dùng protocol mới; PIN3, trạng thái thẻ, đối chiếu danh tính và quyền area vẫn có hiệu lực | Quy trình UI từ tạo NV đến kiosk, test quyền/PIN |

![Luồng nghiệp vụ và khóa](images/card-crypto-flow.svg)
![Từng trường và vùng dữ liệu mã hóa](images/card-fields-aes.svg)

## Demo với cô — khoảng 5 phút

1. Mở `http://localhost:8180/admin` với cổng mặc định hoặc thay bằng `WEB_PORT` trong `.env`, đăng nhập `admin / AgriAdmin@2026`.
2. Thẻ đã cấp → tìm Nguyễn Minh An → **Kiểm tra AES / RSA**. Giải thích 5 trường hồ sơ và ảnh. Từng ô cho thấy giá trị đọc sau giải mã và các byte ciphertext tương ứng; đây không phải 5 khóa AES độc lập.
3. Cuộn xuống xem nonce/ciphertext/tag của record đầu hồ sơ và ảnh. Bấm lại Kiểm tra: challenge thay đổi, ciphertext không đổi vì mới đọc chứ chưa ghi lại.
4. Xem chữ ký 256 byte và public key. Nói rõ public key kiểm tra chữ ký, không dùng giải mã hồ sơ; khóa riêng RSA/AES không được xuất.
5. Mở `/kiosk`, chọn thẻ nv01, PIN `123456`. RSA xác thực thẻ trước, PIN xác thực người dùng sau, quyền area lấy từ DB. Thử điều khiển area được cấp.
6. Muốn trình diễn khóa PIN: **tạo nhân viên/thẻ test riêng**, nhập PIN sai 3 lần. Không khóa thẻ nv01 hay thẻ của người khác để demo. Test tự động đã có thẻ `crypto_...` / `qa_...` cố ý PIN_BLOCKED hoặc REVOKED.

Muốn demo từ đầu: tạo NV mới, app Kotlin hoặc `/employee` gửi ảnh/hồ sơ/PIN, admin duyệt. Applet tạo khóa và mã hóa khi nhận dữ liệu. Cấp thành công phải qua đọc lại so sánh trước khi DB chuyển ACTIVE.

## Kiểm thử đã thực hiện

| Nhóm | Kết quả | Tệp bằng chứng |
|---|---|---|
| Backend | 10 unit test: 7 nền tảng + 3 RSA, không lỗi/bỏ qua | `test-results/card-crypto-unit.txt` |
| CAP | Converter 26.0 thành công; off-card verifier 0 lỗi/0 cảnh báo | `scripts/Build-Card.ps1`; log build tại máy phát triển |
| Oracle APDU | **49 kiểm tra PASS**, gồm CAP production và bản CAP test tạm | `test-results/card-crypto-apdu.json` |
| API + admin responsive UI | **10 kiểm tra PASS**, có xác minh chữ ký độc lập bằng Node crypto | `test-results/card-crypto-web.json` |
| Hồi quy nghiệp vụ | **23 nhóm PASS**: quyền, login, thiết bị, đổi PIN, khóa/thu hồi, ma trận, UI | `test-results/report.json` |
| UI end-to-end | Tạo NV → ảnh/PIN → admin cấp → thẻ nhân viên → kiosk điều khiển và logout, 8 mục PASS | `test-results/workflow-report.json` |
| Tiếng Việt | Title/nội dung admin, employee, kiosk đều đúng | `test-results/vietnamese-report.json` |
| Kotlin native | **OK (1 test), 104.451 giây** trên emulator API37: ảnh/hồ sơ, duyệt/cấp, đọc APDU, diagnostic RSA, đổi mật khẩu, logout và lỗi mạng | `test-results/card-crypto-native.txt` |
| 8 thẻ demo | 8 JPEG đọc đủ từ applet, so sánh toàn bộ byte với ảnh Git | `test-results/demo-card-photos.json` |

Chi tiết APDU: đọc không PIN bị chặn; challenge thiếu byte bị chặn; chữ ký thật hợp lệ, sai khóa/challenge bị từ chối; hồ sơ 512 byte và JPEG 12.288 byte đọc lại đúng; ghi cùng dữ liệu có nonce/ciphertext mới; offset/độ dài vượt giới hạn bị chặn; deselect mất trạng thái PIN; khóa PIN3; EEPROM restart giữ dữ liệu và khóa. Có thử cấp **16 instance** trên một Simulator tạm, khóa khác nhau, thẻ đầu vẫn đọc đúng sau các lượt cấp.

Để kiểm tra tính toàn vẹn GCM, bộ test tạo CAP thử nghiệm trong thư mục tạm. Ba hồ sơ tổng hợp tạo ra ba lỗi khi ghi vào bộ nhớ thẻ. Test xác nhận từng thay đổi bằng cách đọc lại ciphertext và tag qua APDU. Khi đọc hồ sơ để giải mã, cả ba trường hợp đều trả `6982`. CAP production cũng đã trả `6D00` cho INS `7F`. [Kết quả từng phép kiểm tra](../test-results/card-crypto-apdu.json)

Ngày 09/12/2026, lần chạy lại trên Oracle Simulator 26.0 đạt 25/25 kiểm tra với CAP production và 24/24 với CAP thử nghiệm. Dữ liệu PostgreSQL của tám thẻ demo và tám hồ sơ có cùng mã băm trước và sau. Cả tám thẻ vẫn là v2 `ACTIVE`, với hồ sơ `ISSUED`. Simulator demo ở cổng 19085 chạy liên tục trong suốt lần kiểm thử.

Kiểm tra trust boundary: trên thẻ test mới, thay public key DB bằng khóa của nhân viên khác → cả kiosk và diagnostic từ chối; finally khôi phục public key. Không dùng khóa đọc từ chính thẻ trong quá trình login để thay thế khóa đã đăng ký.

Converter có **1 cảnh báo yêu cầu int support**; Oracle Simulator đang dùng hỗ trợ và CAP đã qua verifier/thực thi. Không tuyên bố kiểm thử trên chip thật. Cảnh báo API deprecated không đồng nghĩa lỗi biên dịch.

## Các lỗi phát hiện và đã sửa

- Dùng sai overload `AEADCipher.init` cho GCM: chuyển sang overload online với IV 12 byte theo API Oracle.
- Xóa scratch plaintext ngay sau `sendBytesLong` khiến dữ liệu cuối bị thay đổi trước lúc truyền hoàn tất: copy vào APDU buffer, xóa scratch rồi `setOutgoingAndSend`.
- Cấp nhiều applet làm hết transient/crypto/persistent resources: chia sẻ scratch và engine trong cùng package context, giữ khóa riêng; cấp phát ảnh theo độ dài JPEG thực tế. Xác minh lại bằng 16 thẻ tạm và luồng nhiều NV của ứng dụng.
- Test web cũ chọn thẻ trước khi option tải xong: đợi đúng option và xác nhận lựa chọn trước khi nhập PIN.
- Test Kotlin đợi màn hình Tài khoản mở xong sau refresh, thay vì bấm Đăng xuất khi app còn đang tải; luồng app không bị thay bằng WebView hay mock.

## Trả lời ngắn khi được hỏi

- **AES để làm gì?** Bảo vệ tính bí mật của hồ sơ/ảnh lưu trong thẻ; GCM còn phát hiện dữ liệu bị sửa.
- **RSA để làm gì?** Chứng minh thẻ giữ đúng khóa riêng tương ứng public key đã đăng ký; không dùng RSA mã hóa ảnh.
- **Vì sao cần challenge mới?** Để chữ ký của lượt trước không xác thực được lượt sau.
- **Khóa nằm đâu?** AES và private RSA trong applet; public RSA trong DB. Không có APDU xuất khóa bí mật.
- **PIN khác RSA ở đâu?** RSA xác thực thẻ, PIN kiểm tra người dùng; sau đó DB quyết định quyền.
- **Mỗi trường có khóa riêng không?** Không. Hồ sơ ghép ASCII rồi mã hóa theo đoạn bằng khóa AES của thẻ; ảnh có vùng mã hóa riêng.

## Giới hạn

Main vẫn là môi trường học tập: HTTP nội bộ, SCP03 demo, DB giữ bản gốc hồ sơ/ảnh và PIN mã hóa phục vụ vận hành. AES trên thẻ không bảo vệ toàn bộ DB hoặc APDU đang truyền. Simulator/host không chống can thiệp vật lý như chip. Không kiểm thử NFC/đầu đọc, phần cứng, mất điện thật hoặc nhiều logical channel. Không thay thế các hạng mục của môn Bảo mật ở nhánh riêng.

## Tài liệu chính thức

- [Oracle AEADCipher — GCM init, retrieveTag, verifyTag](https://docs.oracle.com/en/java/javacard/3.2/jcapi/api_classic/javacardx/crypto/AEADCipher.html).
- [Oracle Signature — RSA SHA-256](https://docs.oracle.com/en/java/javacard/3.2/jcapi/api_classic/javacard/security/Signature.html).
- [Oracle Simulator — thuật toán được hỗ trợ](https://docs.oracle.com/en/java/javacard/3.2/jcrns/list-supported-cryptographic-algorithms.html).

Triển khai lại và tiếp tục phát triển: [CARD-CRYPTO-HANDOFF.md](CARD-CRYPTO-HANDOFF.md).
