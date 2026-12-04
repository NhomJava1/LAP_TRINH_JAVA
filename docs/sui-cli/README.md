# Thao tác với Sui CLI

Hướng dẫn vận hành Sui Testnet cho OctaPoint. Phân biệt terminal PowerShell trên máy Windows với terminal Bash bên trong container; chạy lệnh đúng nơi được ghi.

| Tài liệu | Nội dung |
| --- | --- |
| [Docker và ví](docker-va-vi.md) | Mở CLI, chọn mạng, xác định ví Signer, kiểm tra số dư |
| [Xin SUI Testnet](xin-sui-testnet.md) | Faucet một lượt hoặc nhiều lượt, giới hạn số lượng và xử lý lỗi |

Tài liệu cài đặt và Move trước đây vẫn ở [7.Setup/sui-setup.md](../7.Setup/sui-setup.md). Thư mục này dành cho các thao tác vận hành thường dùng; không thay thế các báo cáo kiểm thử lịch sử.

## Trạng thái xác minh

Ngày 04/12/2026: đối chiếu cấu hình Docker trong repo và kiểm tra `--help` trực tiếp trên image `lap_trinh_java-sui-cli:latest`, phiên bản `sui 1.85.1-25e8dad32548`. Đã xác minh mạng và số dư ví Signer bằng SDK trên Testnet. Các lượt faucet trong phiên này hết thời gian chờ, chưa xác nhận cấp coin thành công; vòng lặp xin nhiều lượt là hướng dẫn sử dụng, chưa được chạy hoàn tất.

Ví dụ dùng placeholder cho địa chỉ; không đưa private key, recovery phrase, service token hoặc nội dung `.env` vào tài liệu. Không cần private key của ví nhận để xin coin từ faucet.
