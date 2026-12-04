# Xin thêm SUI Testnet

Mở [Bash trong container Sui CLI và xác định ví nhận](docker-va-vi.md) trước khi chạy các lệnh dưới đây. Các lệnh chỉ xin token Testnet để trả gas thử nghiệm.

## 1. Chuẩn bị

```bash
sui client switch --env testnet
sui client active-env

RECIPIENT="0x_DIEN_DIA_CHI_VI_NHAN"
sui client balance "$RECIPIENT"
```

Nếu đang cấp gas cho Signer, dùng địa chỉ Signer đang chạy, không mặc định dùng ví active của CLI. Thay placeholder trước khi chạy.

## 2. Xin một lượt

```bash
sui client faucet \
  --address "$RECIPIENT" \
  --url https://faucet.testnet.sui.io

sui client balance "$RECIPIENT"
```

Faucet công khai dùng proof of work: CLI phải tính proof trước khi gửi yêu cầu cấp coin. Thời gian xử lý phụ thuộc máy và độ khó; không kết luận thành công khi chưa có phản hồi cấp coin hoặc xác nhận số dư/giao dịch.

## 3. Xin nhiều lượt tuần tự

Faucet không có tùy chọn `--amount` để yêu cầu 10 SUI trong một lượt. Số tiền mỗi lượt do faucet đặt trong `amountMist` của challenge. Tại lần kiểm tra ngày 04/12/2026, challenge Testnet công bố `1000000000` MIST, tương đương **1 SUI**; giá trị này có thể thay đổi.

Ví dụ xin tối đa 10 lượt, dừng ngay khi có lỗi:

```bash
for attempt in $(seq 1 10); do
  echo "Xin SUI Testnet: lượt $attempt/10"
  if ! sui client faucet \
    --address "$RECIPIENT" \
    --url https://faucet.testnet.sui.io; then
    echo "Đã dừng. Kiểm tra số dư và giao dịch trước khi thử lại."
    break
  fi
done

sui client balance "$RECIPIENT"
```

10 lượt thành công chỉ tương đương 10 SUI nếu mỗi lượt thực sự cấp 1 SUI. Vòng lặp chạy tuần tự, không bỏ qua proof hay tăng hạn mức của faucet. Mỗi lượt có thể mất thời gian; chỉ xin số cần dùng.

Muốn nhận 10 SUI trong một giao dịch, cần một ví Testnet khác có đủ SUI chuyển sang. Đây là chuyển tiền từ ví có sẵn, không phải tùy chọn số lượng của faucet.

## 4. Khi gặp lỗi

| Hiện tượng | Cách xử lý |
| --- | --- |
| `sui: command not found` | Đang mở nhầm container hoặc image chưa có CLI; quay lại hướng dẫn Docker |
| Không có môi trường `testnet` | Xem `sui client new-env --help` và cấu hình RPC Testnet theo tài liệu chính thức |
| CLI không hỗ trợ faucet có proof | Kiểm tra `sui --version` và `sui client faucet --help`; dùng image CLI mới hoặc web faucet |
| Timeout, mất kết nối hoặc kết quả cấp coin không rõ | Dừng vòng lặp, giữ output/digest nếu có, kiểm tra giao dịch và số dư trước khi gửi yêu cầu mới |
| `funds_unavailable`, `not_ready`, `overloaded` hoặc HTTP 429 | Đợi rồi thử lại; không chạy nhiều tiến trình xin coin đồng thời |
| Số dư không tăng | Kiểm tra đúng mạng, đúng địa chỉ và tổng `balance`; xem digest nếu faucet đã trả về |

Có thể dùng [web faucet chính thức](https://faucet.sui.io/) với cùng địa chỉ ví. Faucet không yêu cầu private key hay recovery phrase.

Nguồn: [cách dùng faucet và xử lý kết quả không rõ](https://faucet.sui.io/how-to-use/), [Sui Client CLI](https://docs.sui.io/references/cli/client).
