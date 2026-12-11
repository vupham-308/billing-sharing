-- ==============================================================================
-- Migration: 05_email_outbox_payment_cancelled.sql
-- Description: Cho phép loại email PAYMENT_CANCELLED trong email_outbox.type
--              (email báo người nợ và người nhận khi admin hủy yêu cầu thanh toán).
-- Target Database: Microsoft SQL Server 2019+
-- Chạy SAU 04 và TRƯỚC khi deploy backend mới. Chạy lại nhiều lần vẫn an toàn.
-- ==============================================================================

SET NOCOUNT ON;
BEGIN TRANSACTION;

BEGIN TRY
    -- 1. Kiểm tra trước: các giá trị type đang có (phải nằm trong danh sách cho phép).
    IF EXISTS (SELECT 1 FROM dbo.email_outbox WHERE type NOT IN (
        'EMAIL_VERIFICATION', 'PASSWORD_RESET', 'INVOICE_DIGEST', 'STATEMENT', 'DEBT_REMINDER',
        'PAYMENT_CONFIRMED', 'PAYMENT_APPROVED', 'PAYMENT_REJECTED', 'PAYMENT_CANCELLED', 'PASSWORD_CHANGED'))
        THROW 50002, N'email_outbox có giá trị type lạ; kiểm tra dữ liệu trước khi chạy migration.', 1;

    -- 2. Xóa mọi CHECK constraint đang ràng buộc cột type.
    DECLARE @CName NVARCHAR(256);
    SELECT TOP 1 @CName = cc.name
    FROM sys.check_constraints cc
    LEFT JOIN sys.columns c ON c.object_id = cc.parent_object_id AND c.column_id = cc.parent_column_id
    WHERE cc.parent_object_id = OBJECT_ID('dbo.email_outbox')
      AND (c.name = 'type' OR cc.definition LIKE '%\[type\]%' ESCAPE '\');

    WHILE @CName IS NOT NULL
    BEGIN
        EXEC('ALTER TABLE dbo.email_outbox DROP CONSTRAINT [' + @CName + ']');
        PRINT N'[OK] Đã xóa CHECK constraint: ' + @CName;
        SET @CName = NULL;
        SELECT TOP 1 @CName = cc.name
        FROM sys.check_constraints cc
        LEFT JOIN sys.columns c ON c.object_id = cc.parent_object_id AND c.column_id = cc.parent_column_id
        WHERE cc.parent_object_id = OBJECT_ID('dbo.email_outbox')
          AND (c.name = 'type' OR cc.definition LIKE '%\[type\]%' ESCAPE '\');
    END

    -- 3. Tạo lại CHECK constraint có tên cố định, gồm PAYMENT_CANCELLED.
    EXEC('ALTER TABLE dbo.email_outbox WITH CHECK ADD CONSTRAINT CK_email_outbox_type
          CHECK (type IN (''EMAIL_VERIFICATION'', ''PASSWORD_RESET'', ''INVOICE_DIGEST'', ''STATEMENT'', ''DEBT_REMINDER'',
                          ''PAYMENT_CONFIRMED'', ''PAYMENT_APPROVED'', ''PAYMENT_REJECTED'', ''PAYMENT_CANCELLED'', ''PASSWORD_CHANGED''))');
    PRINT N'[OK] Đã tạo CK_email_outbox_type (gồm PAYMENT_CANCELLED)';

    COMMIT TRANSACTION;
    PRINT N'[DONE] Migration 05 hoàn tất';
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    PRINT N'[ERROR] ' + ERROR_MESSAGE();
    THROW;
END CATCH;

-- Kiểm tra sau khi chạy:
-- SELECT name, definition FROM sys.check_constraints WHERE parent_object_id = OBJECT_ID('dbo.email_outbox');
