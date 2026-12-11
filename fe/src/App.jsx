import React from "react";
import { BrowserRouter, Routes, Route, Navigate } from "react-router-dom";
import { AuthProvider } from "./context/AuthContext";
import AppShell from "./components/layout/AppShell";
import Home from "./pages/Home";
import Groups from "./pages/Groups";
import Statements from "./pages/Statements";
import Account from "./pages/Account";
import ResetPassword from "./pages/ResetPassword";
import VerifyEmail from "./pages/VerifyEmail";
import OAuthCallback from "./pages/OAuthCallback";
import PaymentRequestDetail from "./pages/PaymentRequestDetail";
import GroupStatementDetail from "./pages/GroupStatementDetail";
import AdminOutbox from "./pages/AdminOutbox";
import AdminTransactions from "./pages/AdminTransactions";
import AdminReconciliation from "./pages/AdminReconciliation";
import AdminPaymentRequests from "./pages/AdminPaymentRequests";
import AdminStatements from "./pages/AdminStatements";
import AdminUsers from "./pages/AdminUsers";
import AdminAuditLogs from "./pages/AdminAuditLogs";
import SepayGuide from "./pages/SepayGuide";

import ProtectedRoute from "./components/ProtectedRoute";

export default function App() {
  return (
    <AuthProvider>
      <BrowserRouter>
        <Routes>
          {/* Đường dẫn tiếp nhận chuyển hướng từ Google OAuth */}
          <Route path="/callback" element={<OAuthCallback />} />
          <Route path="/billing-sharing/callback" element={<OAuthCallback />} />

          {/* Đường dẫn xác thực email */}
          <Route path="/verify-email" element={<VerifyEmail />} />
          <Route path="/billing-sharing/verify-email" element={<VerifyEmail />} />

          {/* Đường dẫn độc lập cho trang Đặt lại mật khẩu từ email */}
          <Route path="/reset-password" element={<ResetPassword />} />
          <Route path="/billing-sharing/reset-password" element={<ResetPassword />} />

          {/* Các trang người dùng dùng chung khung: sidebar desktop, thanh tab mobile. Chưa đăng nhập thì hiện form đăng nhập. */}
          <Route element={<AppShell />}>
            <Route path="/" element={<Home />} />
            <Route path="/groups" element={<Groups />} />
            <Route path="/groups/:groupId" element={<Groups />} />
            <Route path="/statements" element={<Statements />} />
            <Route path="/account" element={<Account />} />
            <Route path="/groups/:groupId/statements" element={<GroupStatementDetail />} />
            <Route path="/billing-sharing/groups/:groupId/statements" element={<GroupStatementDetail />} />
            <Route path="/payment-requests/:id" element={<PaymentRequestDetail />} />
            <Route path="/billing-sharing/payment-requests/:id" element={<PaymentRequestDetail />} />
          </Route>

          {/* Trang quản trị Email Outbox (yêu cầu quyền ADMIN) */}
          <Route path="/admin" element={<Navigate to="/admin/reconciliation" replace />} />
          <Route path="/billing-sharing/admin" element={<Navigate to="/admin/reconciliation" replace />} />
          <Route path="/admin/reconciliation" element={<ProtectedRoute requireAdmin={true}><AdminReconciliation /></ProtectedRoute>} />
          <Route path="/billing-sharing/admin/reconciliation" element={<ProtectedRoute requireAdmin={true}><AdminReconciliation /></ProtectedRoute>} />
          <Route path="/admin/payment-requests" element={<ProtectedRoute requireAdmin={true}><AdminPaymentRequests /></ProtectedRoute>} />
          <Route path="/billing-sharing/admin/payment-requests" element={<ProtectedRoute requireAdmin={true}><AdminPaymentRequests /></ProtectedRoute>} />
          <Route path="/admin/payment-requests/:id" element={<ProtectedRoute requireAdmin={true}><AdminPaymentRequests /></ProtectedRoute>} />
          <Route path="/billing-sharing/admin/payment-requests/:id" element={<ProtectedRoute requireAdmin={true}><AdminPaymentRequests /></ProtectedRoute>} />
          <Route path="/admin/statements" element={<ProtectedRoute requireAdmin={true}><AdminStatements /></ProtectedRoute>} />
          <Route path="/billing-sharing/admin/statements" element={<ProtectedRoute requireAdmin={true}><AdminStatements /></ProtectedRoute>} />
          <Route path="/admin/users" element={<ProtectedRoute requireAdmin={true}><AdminUsers /></ProtectedRoute>} />
          <Route path="/billing-sharing/admin/users" element={<ProtectedRoute requireAdmin={true}><AdminUsers /></ProtectedRoute>} />
          <Route path="/admin/audit-logs" element={<ProtectedRoute requireAdmin={true}><AdminAuditLogs /></ProtectedRoute>} />
          <Route path="/billing-sharing/admin/audit-logs" element={<ProtectedRoute requireAdmin={true}><AdminAuditLogs /></ProtectedRoute>} />
          <Route path="/admin/transactions" element={<ProtectedRoute requireAdmin={true}><AdminTransactions /></ProtectedRoute>} />
          <Route path="/billing-sharing/admin/transactions" element={<ProtectedRoute requireAdmin={true}><AdminTransactions /></ProtectedRoute>} />
          <Route
            path="/admin/outbox"
            element={
              <ProtectedRoute requireAdmin={true}>
                <AdminOutbox />
              </ProtectedRoute>
            }
          />
          <Route
            path="/billing-sharing/admin/outbox"
            element={
              <ProtectedRoute requireAdmin={true}>
                <AdminOutbox />
              </ProtectedRoute>
            }
          />

          {/* Trang hướng dẫn thiết lập SePay Webhook */}
          <Route path="/guides/sepay-setup" element={<SepayGuide />} />
          <Route path="/billing-sharing/guides/sepay-setup" element={<SepayGuide />} />

          {/* Đường dẫn đăng nhập trực tiếp trỏ về / */}
          <Route path="/login" element={<Navigate to="/" replace />} />
          <Route path="/billing-sharing/login" element={<Navigate to="/" replace />} />

          {/* Giữ tương thích ngược cho link cũ /billing-sharing và fallback các đường dẫn khác về / */}
          <Route path="/billing-sharing" element={<Navigate to="/" replace />} />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </BrowserRouter>
    </AuthProvider>
  );
}
