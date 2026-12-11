-- SQL Server. Chạy trên DB chứa sao kê trong ảnh.
-- Bước 1: tìm ID, rồi điền các biến ở bước 2.
SELECT id, full_name, email FROM dbo.users
WHERE full_name IN (N'Minhh', N'Duy Thành Nguyễn');

SELECT TOP (20) sp.id AS period_id, sp.group_id, g.name AS group_name,
       sp.period_number, sp.start_date, sp.end_date
FROM dbo.statement_periods sp
JOIN dbo.groups g ON g.id = sp.group_id
ORDER BY sp.end_date DESC;

-- Bước 2: điền ID. Chạy với @Apply = 0 để xem trước.
-- Sau khi kiểm tra đúng ba dòng, đổi @Apply = 1 và chạy lại bước 2.
DECLARE @PeriodId uniqueidentifier = NULL; -- ID kỳ đã thanh toán hết
DECLARE @MinhId uniqueidentifier = NULL;
DECLARE @ThanhId uniqueidentifier = NULL;
DECLARE @Apply bit = 0;

SET NOCOUNT ON;
SET XACT_ABORT ON;

IF @PeriodId IS NULL OR @MinhId IS NULL OR @ThanhId IS NULL
    THROW 50001, N'Điền PeriodId, MinhId và ThanhId trước khi chạy.', 1;

DECLARE @GroupId uniqueidentifier;
DECLARE @Snapshot nvarchar(max);
SELECT @GroupId = group_id, @Snapshot = snapshot_json
FROM dbo.statement_periods WHERE id = @PeriodId;

IF @GroupId IS NULL OR ISJSON(@Snapshot) <> 1
    THROW 50002, N'Không tìm thấy kỳ sao kê hoặc snapshot không hợp lệ.', 1;

BEGIN TRANSACTION;
BEGIN TRY
    DECLARE @Requests TABLE (id uniqueidentifier PRIMARY KEY);
    INSERT INTO @Requests (id)
    SELECT DISTINCT TRY_CONVERT(uniqueidentifier, JSON_VALUE(j.value, '$.requestId'))
    FROM OPENJSON(@Snapshot, '$.items') j
    WHERE TRY_CONVERT(uniqueidentifier, JSON_VALUE(j.value, '$.requestId')) IS NOT NULL;

    IF NOT EXISTS (SELECT 1 FROM @Requests)
        THROW 50003, N'Kỳ này không có request để kiểm chứng thanh toán.', 1;

    IF EXISTS (
        SELECT 1 FROM @Requests r
        LEFT JOIN dbo.payment_requests pr WITH (UPDLOCK, HOLDLOCK) ON pr.id = r.id
        WHERE pr.id IS NULL OR pr.status IS NULL OR pr.status <> 'COMPLETED'
          OR COALESCE(pr.group_id, (SELECT t.group_id FROM dbo.transactions t
                                   WHERE t.id = pr.transaction_id)) <> @GroupId
    )
        THROW 50004, N'Có request chưa COMPLETED hoặc không thuộc nhóm của kỳ.', 1;

    DECLARE @Expected TABLE (
        title nvarchar(255), created_minute datetime2,
        total_amount bigint, share_amount bigint
    );
    INSERT INTO @Expected VALUES
        (N'Đi chợ', '2026-09-27T12:59:00', 21000, 7000),
        (N'KARA', '2026-09-30T10:16:00', 20420, 6807),
        (N'tiền ăn tối', '2026-09-30T21:10:00', 114000, 38000);

    -- created_at dùng giờ hiển thị trong ảnh. Nếu DB lưu UTC, cần đổi
    -- created_minute tương ứng trước khi chạy; script sẽ dừng nếu không khớp.
    DECLARE @Targets TABLE (id uniqueidentifier PRIMARY KEY);
    INSERT INTO @Targets (id)
    SELECT s.id
    FROM dbo.transaction_sharing_members s WITH (UPDLOCK, HOLDLOCK)
    JOIN dbo.transactions t ON t.id = s.transaction_id
    JOIN @Expected e ON t.title = e.title
       AND t.total_amount = e.total_amount AND s.share_amount = e.share_amount
       AND t.created_at >= e.created_minute
       AND t.created_at < DATEADD(minute, 1, e.created_minute)
    WHERE t.group_id = @GroupId AND t.payer_id = @ThanhId
      AND s.user_id = @MinhId AND ISNULL(t.is_adjustment, 0) = 0;

    IF (SELECT COUNT(*) FROM @Targets) <> 3
        THROW 50005, N'Không khớp chính xác 3 phần trong ảnh. Kiểm tra ID và giờ DB.', 1;

    SELECT s.id AS share_id, t.id AS transaction_id, t.title,
           t.created_at, s.share_amount, s.is_paid, s.paid_at
    FROM @Targets x
    JOIN dbo.transaction_sharing_members s ON s.id = x.id
    JOIN dbo.transactions t ON t.id = s.transaction_id;

    -- Không đóng các phần đang thuộc yêu cầu chưa hoàn tất khác.
    IF EXISTS (
        SELECT 1 FROM @Targets x JOIN dbo.payment_requests pr
          ON pr.sharing_member_id = x.id OR EXISTS (
              SELECT 1 FROM dbo.payment_request_shares prs
              WHERE prs.payment_request_id = pr.id AND prs.sharing_member_id = x.id)
        WHERE pr.status IN ('PENDING', 'WAITING_APPROVE')
    )
        THROW 50006, N'Phần chia đang liên kết với request chưa hoàn tất.', 1;

    IF @Apply = 1
    BEGIN
        DECLARE @PaidAt datetime2;
        SELECT @PaidAt = MAX(pr.completed_at)
        FROM @Requests r JOIN dbo.payment_requests pr ON pr.id = r.id;
        IF @PaidAt IS NULL
            THROW 50007, N'Không có completed_at để ghi nhận thời điểm thanh toán.', 1;

        UPDATE s
        SET is_paid = 1, paid_at = COALESCE(s.paid_at, @PaidAt),
            updated_at = SYSDATETIME()
        OUTPUT inserted.id AS share_id, deleted.is_paid AS old_is_paid,
               inserted.is_paid AS new_is_paid, inserted.paid_at
        FROM dbo.transaction_sharing_members s
        JOIN @Targets x ON x.id = s.id
        WHERE ISNULL(s.is_paid, 0) = 0;
    END;

    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
