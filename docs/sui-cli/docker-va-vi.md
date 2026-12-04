# Docker, mạng và ví Sui

## 1. Mở Sui CLI từ PowerShell

Chạy ở thư mục gốc repo, nơi chứa `docker-compose.yml`:

```powershell
docker compose run --rm --no-deps sui-cli bash
```

Compose đã cấu hình service `sui-cli` để mở Bash, mount volume `sui-config` vào `/root/.sui` và thư mục contracts vào `/workspace/contracts`. Container tạm bị xóa khi thoát nhưng dữ liệu ví trong volume vẫn được giữ.

Nếu image chưa được build:

```powershell
docker compose build sui-cli
docker compose run --rm --no-deps sui-cli bash
```

Nếu muốn dùng volume `octapoint-sui-config` của hướng dẫn setup cũ, mở container với volume đó một cách rõ ràng:

```powershell
docker run -it --rm --entrypoint bash `
  -v octapoint-sui-config:/root/.sui `
  lap_trinh_java-sui-cli:latest
```

Image có `ENTRYPOINT=sui`, vì vậy lệnh `docker run` trực tiếp phải dùng `--entrypoint bash`. Volume của Compose và `octapoint-sui-config` có thể chứa các ví khác nhau; chọn đúng volume đang dùng, không tạo ví mới chỉ vì đang mở nhầm volume.

Nếu đã mở terminal của container CLI trong Docker Desktop và có sẵn lệnh `sui`, tiếp tục ngay phần 2. Container `octapoint_signer` chạy Node.js, không phải container CLI Sui.

## 2. Kiểm tra mạng và địa chỉ trong Bash

```bash
sui --version
sui client envs
sui client active-env
sui client active-address
sui client addresses
```

Chuyển CLI sang Testnet trước các thao tác trong hướng dẫn này:

```bash
sui client switch --env testnet
sui client active-env
```

Lệnh này đổi mạng của CLI trong volume cấu hình; không đổi cấu hình Signer đang chạy.

## 3. Xác định đúng ví Signer

Ví active của CLI có thể khác ví trả gas của Signer. Từ **PowerShell trên máy host**, đọc địa chỉ công khai và RPC của Signer mà không xuất khóa bí mật:

```powershell
docker exec octapoint_signer node --input-type=module -e 'import {config} from "./dist/config.js"; import {keypair} from "./dist/sui.js"; console.log(JSON.stringify({rpcUrl:config.rpcUrl,address:keypair?.toSuiAddress()}));'
```

Nếu địa chỉ trống hoặc Signer chưa được cấu hình, xử lý cấu hình Signer trước. Không mặc định ví active của CLI là ví Signer.

Quay lại **Bash trong container CLI**, thay placeholder bằng địa chỉ công khai vừa kiểm tra:

```bash
RECIPIENT="0x_DIEN_DIA_CHI_VI_NHAN"
sui client balance "$RECIPIENT"
sui client gas "$RECIPIENT"
```

Địa chỉ Sui đầy đủ có dạng `0x` và 64 ký tự hexadecimal. Với faucet, chỉ cần chỉ định ví nhận; không cần import khóa của ví đó hoặc chuyển ví active.

`balance` dùng để xem tổng số dư. Faucet mới có thể cấp tiền vào address balance thay vì tạo coin object riêng, nên danh sách gas coin object không đủ để kết luận chưa nhận được tiền.

## 4. Thoát CLI

```bash
exit
```

Không xóa volume ví khi chỉ muốn thoát terminal.

Tham khảo: [Sui Client CLI](https://docs.sui.io/references/cli/client), [coins và address balances](https://sdk.mystenlabs.com/sui/transactions/coins-and-balances).
