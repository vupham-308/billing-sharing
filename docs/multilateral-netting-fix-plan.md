# Kế hoạch sửa cấn trừ đa chiều và trạng thái hóa đơn

## Bản sửa trạng thái đã triển khai

- Đã hợp nhất `sharingMembers` và `sharingMember` khi hoàn tất thanh toán.
- Đã tái hiện bằng JPA/H2: khi khoản nợ A–B được chuyển hết sang A trả C, các share chiều ngược B–A bị bỏ sót vì chỉ chuyển `debtShares`, không chuyển `nettedShares`. Hai test có nợ chiều ngược thất bại trước bản sửa.
- Đã sửa: chuyển cả `nettedShares` khi `edgeAB.netAmount == 0`, để các share này được lưu vào join table và `transferredShareIds`. Nếu vẫn còn nợ A–B, giữ chúng ở yêu cầu A–B còn lại.
- Test flush/clear đọc lại DB bao phủ cả hai thứ tự trả, ca 100/500/500 và ca có ba khoản chiều ngược 7.000/6.807/38.000. Kiểm tra payer/người chịu nợ của giao dịch tạm, thời điểm PAID, xóa điều chỉnh, số dư cuối và response chi tiết transaction.
- Bản sửa áp dụng khi tạo sao kê mới. Không tự chữa dữ liệu của các sao kê cũ đã tạo thiếu liên kết; dùng đối soát/SQL sửa riêng.
- Các mục thay thuật toán và phân bổ theo số tiền bên dưới chưa được triển khai trong bản sửa trạng thái này.

## Kết quả kiểm tra mã nguồn

- Ca cần tái hiện: A nợ B 100, A nợ C 500, B nợ C 500; sao kê sinh A trả C 600 và B trả C 400.
- Khi tạo yêu cầu, ScheduledTaskService gắn phần B nợ C vào sharingMembers của yêu cầu B trả C. completePaymentInternal đánh dấu các phần chia liên kết là đã trả. Vì vậy, nếu liên kết được lưu đầy đủ và cả hai yêu cầu COMPLETED, cả ba phần chia gốc phải PAID.
- Bấm xác nhận đã chuyển chỉ đổi thành WAITING_APPROVE; phải được duyệt hoặc webhook hoàn tất mới cập nhật phần chia.
- Dashboard.handleApproveCredit và handleRefreshQrStatus cập nhật yêu cầu thanh toán nhưng không tải lại danh sách Transaction. Đây là khả năng hiển thị dữ liệu cũ, chưa phải kết luận về dữ liệu thực tế.
- Đã chạy MultilateralNettingTest và PaymentRequestServiceTest: 10 test pass. Các test thanh toán đa chiều tự dựng PaymentRequest và chưa kiểm tra phần chia B nợ C sau toàn bộ quy trình; chưa có bằng chứng tái hiện lỗi DB của ca báo cáo.
- Chưa kiểm tra dữ liệu môi trường xảy ra lỗi.

### Phát hiện liên quan transaction A–B bị `UNPAID`

- Database SQL Server local hiện trỏ tới `localhost:1433 / billing_sharing`, nhưng các bảng `transactions`, `transaction_sharing_members` và `payment_requests` đang rỗng; chưa có bản ghi thực tế để truy ngược ca người dùng báo cáo.
- Test backend hiện tại dùng Mockito, chưa kiểm tra quan hệ JPA `payment_request_shares` sau `flush/clear`. Vì vậy việc kiểm tra object trong bộ nhớ chưa chứng minh được liên kết A–B đã được ghi và đọc lại từ DB.
- `PaymentRequest` có đồng thời `sharingMembers` và `sharingMember`. Logic hiện tại dùng `if/else if`: nếu collection có ít nhất một phần tử nhưng thiếu share A–B, field đơn sẽ không được xử lý. Khi đó PaymentRequest có thể `COMPLETED` nhưng transaction A–B 100.000đ vẫn `UNPAID`.
- Ca cần tái hiện riêng: A → C 600.000đ `COMPLETED`, B → C 400.000đ `COMPLETED`, nhưng share A → B 100.000đ vẫn `UNPAID`.

Khi sửa, luôn hợp nhất `sharingMembers` và `sharingMember` theo share ID, loại trùng, rồi đánh dấu toàn bộ share liên quan là `PAID`. Bổ sung test JPA có `flush()` và `clear()` trước khi đọc lại PaymentRequest và TransactionSharingMember để xác nhận quan hệ A–B được lưu thật trong bảng liên kết.

## 1. Tái hiện trước khi sửa

Viết test tích hợp đi từ hóa đơn thật qua processSummaryForGroup, lưu quan hệ payment_request_shares, rồi thanh toán qua service. Flush và clear persistence context trước khi đọc lại để tránh kết luận dựa trên object trong bộ nhớ.

Chạy cả A trước B và B trước A; sau cùng kiểm tra:

- Hai yêu cầu COMPLETED, đúng 600/400.
- Ba phần chia A-B, A-C, B-C đều PAID và có paidAt.
- Không còn giao dịch điều chỉnh tạm của hai yêu cầu.
- Số dư người dùng và thành viên nhóm đúng; chạy lại sao kê không sinh lại nợ đã trả.
- API chi tiết hóa đơn trả trạng thái đúng của từng thành viên.

Kiểm tra riêng việc chỉ xác nhận chuyển tiền: WAITING_APPROVE không được xem là hoàn tất. Kiểm tra cả duyệt thủ công và webhook.

Đối với dữ liệu gặp lỗi, đối chiếu request ID, transaction/share ID, trạng thái yêu cầu, bảng liên kết và giao dịch isAdjustment. Nếu API đã PAID nhưng UI còn UNPAID thì xử lý làm mới; nếu DB còn UNPAID thì truy ngược liên kết và việc hoàn tất. Không tự sửa dữ liệu khi chưa xác định nguồn lệch.

## 2. Sửa lỗi trạng thái theo kết quả tái hiện

- UI: sau duyệt hoặc phát hiện chuyển sang COMPLETED, tải lại các Transaction liên quan, công nợ và số dư. Kiểm tra cả màn chi tiết và Dashboard.
- Backend: nếu tái hiện thiếu liên kết, sửa việc lưu đầy đủ các phần chia; không dùng một primaryShare để thay thế danh sách khi yêu cầu thực tế thanh toán nhiều phần chia.
- Hoàn tất phải nguyên tử và chống xử lý lặp; kiểm tra thanh toán đồng thời, webhook lặp, cạnh tranh giữa webhook và duyệt thủ công.
- Dọn điều chỉnh phải có thể phát hiện và phục hồi lỗi, tránh để yêu cầu đã hoàn tất nhưng điều chỉnh còn treo mà không có cơ chế đối soát.

### Quy tắc trạng thái cho chuỗi A → B → C

Với phần cấn trừ `k` của A nợ B được chuyển sang A trả C:

- Nếu A trả C trước: tạo transaction điều chỉnh `payer = B`, phần chịu nợ là C, số tiền `k`. Đồng thời mọi transaction sharing member thuộc phần A nợ B đã được chuyển sang payment request này phải chuyển `isPaid = true` ngay. Khi B trả C, xóa transaction điều chỉnh; không được mở lại các transaction A–B.
- Nếu B trả C trước: tạo transaction điều chỉnh `payer = C`, phần chịu nợ là B, số tiền `k`. Các transaction A nợ B vẫn giữ `isPaid = false`, vì A chưa hoàn tất nghĩa vụ trả thay. Chỉ khi A trả C thành công mới đánh dấu toàn bộ các transaction A–B tương ứng là `PAID` và xóa transaction điều chỉnh.
- Hai nhánh phải dùng cùng một tập share được liên kết, không suy ra lại theo số dư hiện tại. Nếu `k` chỉ là một phần của tổng A nợ B, chỉ phần được chuyển mới được đóng; phần còn lại vẫn `UNPAID`.
- Việc cập nhật phải bao phủ cả `PaymentRequest.sharingMembers` và `PaymentRequest.sharingMember`, hợp nhất theo share ID để không bỏ sót share chính khi collection bị thiếu hoặc chưa được tải.

## 3. Thay thuật toán cấn trừ

Tách tính toán thành service thuần, nhận tập nợ hợp lệ trong một nhóm. Giữ nguyên các nghĩa vụ đã được giữ chỗ bởi yêu cầu PENDING/WAITING_APPROVE; không thay người nhận hoặc số tiền của yêu cầu đang chờ.

Tính số dư ròng trên tập nợ đầu vào: phải thu trừ phải trả. Ghép người có số dư âm với người có số dư dương, chuyển min(số phải trả còn lại, số phải thu còn lại). Ưu tiên cặp bằng tiền, sau đó theo số dư lớn nhất và UUID để phá hòa; cập nhật thứ tự sau mỗi lần ghép.

Thuật toán phải cho kết quả ổn định khi đảo đầu vào, triệt tiêu vòng nợ có số dư bằng 0, không tạo chuyển khoản hai chiều, bảo toàn số dư từng người. Đây là phương án giảm số lượt chuyển, không cam kết cực tiểu toàn cục. Tìm số lượt ít nhất tuyệt đối là mục tiêu tối ưu riêng, không được tuyên bố đạt chỉ nhờ cách ghép tham lam.

## 4. Theo dõi thanh toán theo số tiền phân bổ

Không mở rộng thuật toán mới trên metadata chỉ có một transferredUser/linkedPaymentRequestId. Một phần chia có thể được xử lý bởi nhiều thanh toán và một thanh toán có thể xử lý nhiều phần chia.

- Lưu batch sao kê, nghĩa vụ gốc và các khoản phân bổ theo số tiền, gồm cấn trừ và thanh toán; giữ được đường giải trình tới hóa đơn gốc.
- Quy định rõ mỗi khoản phân bổ được ghi nhận khi nào. Phần chia chỉ PAID khi tổng đã xử lý đủ shareAmount; không đánh dấu toàn bộ hóa đơn khi chỉ chuyển một phần nợ.
- Cấn trừ không cần tiền mặt phải có bản ghi đối soát riêng, kể cả khi không sinh PaymentRequest.
- Tổng thay đổi công nợ phải khớp tiền thực chuyển và phần cấn trừ, không cập nhật số dư hai lần.
- Thiết kế chuyển tiếp cho yêu cầu cũ: tiếp tục hoàn tất bằng dữ liệu cũ hoặc chuyển đổi có kiểm chứng; không tính lại âm thầm yêu cầu đang chờ.

## 5. Kiểm thử và triển khai

- Ca 100/500/500, cả hai thứ tự thanh toán; nhiều hóa đơn cùng cặp.
- Chuỗi, nhánh nhiều người nhận, vòng ba/bốn người; nợ đối ứng sinh ra sau cấn trừ.
- B nợ C về 0 sau cấn trừ; không được bỏ rơi hóa đơn vì không có yêu cầu B trả C.
- Chỉ cấn trừ một phần khoản A nợ B; một người tham gia nhiều lần chuyển nợ.
- Đảo thứ tự đầu vào cho cùng kết quả; kiểm tra bảo toàn tiền và trạng thái sau reload DB/API/UI.
- Chốt sao kê lặp, thanh toán đồng thời, webhook lặp và rollback khi lỗi.
- Báo cáo đối soát dữ liệu cũ trước khi sửa; chỉ sửa các bản ghi có chứng cứ đầy đủ, lưu dấu vết và không thay số dư đã đúng.

Thứ tự triển khai: tái hiện và sửa trạng thái trước; hoàn thiện mô hình phân bổ; thay thuật toán; đối soát dữ liệu cũ. Tiêu chí hoàn thành: mọi nghĩa vụ đã xử lý đủ đều PAID, không còn điều chỉnh treo sau khi hoàn tất, không tái sinh nợ, kết quả cấn trừ ổn định và bảo toàn số dư.
