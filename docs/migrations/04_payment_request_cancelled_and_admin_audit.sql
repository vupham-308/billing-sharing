-- ==============================================================================
-- Migration: 04_payment_request_cancelled_and_admin_audit.sql
-- Description:
--   1. Cho phép trạng thái CANCELLED trong payment_requests.status (admin hủy yêu cầu thanh toán).
--   2. Tạo bảng admin_audit_logs (nhật ký thao tác admin). Hibernate ddl-auto=update cũng tự tạo bảng
--      này; phần 2 chỉ để chủ động tạo trước và bỏ qua nếu đã có.
-- Target Database: Microsoft SQL Server 2019+
-- Chạy TRƯỚC khi deploy backend mới. Chạy lại nhiều lần vẫn an toàn.
-- ==============================================================================

SET NOCOUNT ON;
BEGIN TRANSACTION;

BEGIN TRY
    -- Kiểm tra trước: các giá trị status đang có (phải nằm trong 4 giá trị cho phép).
    IF EXISTS (SELECT 1 FROM dbo.payment_requests
               WHERE status NOT IN ('PENDING', 'WAITING_APPROVE', 'COMPLETED', 'CANCELLED'))
        THROW 50001, N'payment_requests có giá trị status lạ; kiểm tra dữ liệu trước khi chạy migration.', 1;

    -- 1a. Xóa mọi CHECK constraint đang ràng buộc cột status (Hibernate tự sinh tên dạng CK__payment_r__statu__XXXX).
    DECLARE @CName NVARCHAR(256);
    SELECT TOP 1 @CName = cc.name
    FROM sys.check_constraints cc
    LEFT JOIN sys.columns c ON c.object_id = cc.parent_object_id AND c.column_id = cc.parent_column_id
    WHERE cc.parent_object_id = OBJECT_ID('dbo.payment_requests')
      AND (c.name = 'status' OR cc.definition LIKE '%\[status\]%' ESCAPE '\');

    WHILE @CName IS NOT NULL
    BEGIN
        EXEC('ALTER TABLE dbo.payment_requests DROP CONSTRAINT [' + @CName + ']');
        PRINT N'[OK] Đã xóa CHECK constraint: ' + @CName;
        SET @CName = NULL;
        SELECT TOP 1 @CName = cc.name
        FROM sys.check_constraints cc
        LEFT JOIN sys.columns c ON c.object_id = cc.parent_object_id AND c.column_id = cc.parent_column_id
        WHERE cc.parent_object_id = OBJECT_ID('dbo.payment_requests')
          AND (c.name = 'status' OR cc.definition LIKE '%\[status\]%' ESCAPE '\');
    END

    -- 1b. Tạo lại CHECK constraint có tên cố định, gồm CANCELLED.
    EXEC('ALTER TABLE dbo.payment_requests WITH CHECK ADD CONSTRAINT CK_payment_requests_status
          CHECK (status IN (''PENDING'', ''WAITING_APPROVE'', ''COMPLETED'', ''CANCELLED''))');
    PRINT N'[OK] Đã tạo CK_payment_requests_status (PENDING, WAITING_APPROVE, COMPLETED, CANCELLED)';

    -- 2. Bảng nhật ký thao tác admin.
    IF OBJECT_ID('dbo.admin_audit_logs', 'U') IS NULL
    BEGIN
        CREATE TABLE dbo.admin_audit_logs (
            id          UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
            actor_id    UNIQUEIDENTIFIER NULL,
            actor_name  NVARCHAR(255)    NULL,
            action      VARCHAR(64)      NOT NULL,
            target_type VARCHAR(64)      NOT NULL,
            target_id   VARCHAR(64)      NULL,
            reason      NVARCHAR(1000)   NULL,
            detail_json NVARCHAR(MAX)    NULL,
            created_at  DATETIME2(6)     NOT NULL
        );
        CREATE INDEX IX_admin_audit_logs_created ON dbo.admin_audit_logs (created_at);
        CREATE INDEX IX_admin_audit_logs_target ON dbo.admin_audit_logs (target_id);
        PRINT N'[OK] Đã tạo bảng admin_audit_logs';
    END
    ELSE
        PRINT N'[SKIP] Bảng admin_audit_logs đã tồn tại';

    COMMIT TRANSACTION;
    PRINT N'[DONE] Migration 04 hoàn tất';
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    PRINT N'[ERROR] ' + ERROR_MESSAGE();
    THROW;
END CATCH;

-- Kiểm tra sau khi chạy:
-- SELECT name, definition FROM sys.check_constraints WHERE parent_object_id = OBJECT_ID('dbo.payment_requests');
