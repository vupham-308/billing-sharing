import useConfirmation from "../components/common/useConfirmation";
import React, { useState, useEffect } from "react";
import { useParams, Link, useNavigate } from "react-router-dom";
import {
  Receipt,
  CreditCard,
  ArrowLeft,
  CheckCircle2,
  AlertCircle,
  Clock,
  Copy,
  Check,
  QrCode,
  ShieldAlert,
  UserCheck,
  XCircle,
} from "lucide-react";
import { useAuth } from "../context/AuthContext";
import { paymentRequestApi } from "../services/api";
import Navbar from "../components/Navbar";
import TransferBreakdown from "../components/TransferBreakdown";

export default function PaymentRequestDetail() {
  const { confirmAction, confirmationPopup } = useConfirmation();
  const { id } = useParams();
  const { user } = useAuth();
  const navigate = useNavigate();

  const [request, setRequest] = useState(null);
  const [loading, setLoading] = useState(true);
  const [actionLoading, setActionLoading] = useState(false);
  const [error, setError] = useState("");
  const [successMsg, setSuccessMsg] = useState("");
  const [copiedField, setCopiedField] = useState(null);

  const fetchDetail = async () => {
    setLoading(true);
    setError("");
    try {
      const data = await paymentRequestApi.getDetail(id);
      setRequest(data);
    } catch (err) {
      setError(err.response?.data?.message || "Không thể tải thông tin yêu cầu thanh toán.");
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (id) {
      fetchDetail();
    }
  }, [id]);

  const handleCopy = (text, field) => {
    navigator.clipboard.writeText(text);
    setCopiedField(field);
    setTimeout(() => setCopiedField(null), 2000);
  };

  const handleConfirmPaid = async () => {
    if (!(await confirmAction("Bạn xác nhận đã chuyển tiền thành công cho chủ nợ?"))) return;
    setActionLoading(true);
    setError("");
    setSuccessMsg("");
    try {
      await paymentRequestApi.confirmPaid(id);
      setSuccessMsg("Đã xác nhận chuyển tiền thành công! Hệ thống đã gửi thông báo đến chủ nợ để duyệt.");
      fetchDetail();
    } catch (err) {
      setError(err.response?.data?.message || "Lỗi khi xác nhận chuyển tiền");
    } finally {
      setActionLoading(false);
    }
  };

  const handleApprove = async () => {
    if (!(await confirmAction("Bạn xác nhận đã nhận được tiền từ người nợ?"))) return;
    setActionLoading(true);
    setError("");
    setSuccessMsg("");
    try {
      await paymentRequestApi.approve(id);
      setSuccessMsg("Đã duyệt nhận tiền thành công! Khoản nợ đã được đánh dấu hoàn tất.");
      fetchDetail();
    } catch (err) {
      setError(err.response?.data?.message || "Lỗi khi duyệt nhận tiền");
    } finally {
      setActionLoading(false);
    }
  };

  const handleReject = async () => {
    if (!(await confirmAction("Bạn có chắc muốn từ chối yêu cầu thanh toán này và yêu cầu người nợ chuyển lại?"))) return;
    setActionLoading(true);
    setError("");
    setSuccessMsg("");
    try {
      await paymentRequestApi.reject(id);
      setSuccessMsg("Đã từ chối xác nhận nhận tiền. Khoản nợ đã chuyển về trạng thái PENDING.");
      fetchDetail();
    } catch (err) {
      setError(err.response?.data?.message || "Lỗi khi từ chối thanh toán");
    } finally {
      setActionLoading(false);
    }
  };

  if (loading) {
    return (
      <div className="min-h-screen bg-slate-50 flex items-center justify-center p-4">
      {confirmationPopup}
        <div className="text-center text-slate-500 text-sm">Đang tải thông tin yêu cầu thanh toán...</div>
      </div>
    );
  }

  if (error && !request) {
    return (
      <div className="min-h-screen bg-slate-50 flex items-center justify-center p-4">
      {confirmationPopup}
        <div className="bg-white p-8 rounded-2xl shadow-xs border border-slate-200 max-w-md w-full text-center space-y-4">
          <AlertCircle className="w-12 h-12 text-red-500 mx-auto" />
          <h2 className="text-base font-bold text-slate-900">Không thể truy cập</h2>
          <p className="text-xs text-slate-600">{error}</p>
          <Link
            to="/billing-sharing"
            className="inline-flex items-center gap-1.5 px-4 py-2 bg-indigo-600 text-white rounded-xl text-xs font-semibold shadow-xs"
          >
            <ArrowLeft className="w-4 h-4" />
            <span>Về trang chủ</span>
          </Link>
        </div>
      </div>
    );
  }

  const isDebtor = user?.id === request.debtor?.id;
  const isCreditor = user?.id === request.creditor?.id;
  const isAdmin = user?.role === "ADMIN";

  const isPending = request.status === "PENDING";
  const isWaitingApprove = request.status === "WAITING_APPROVE";
  const isCompleted = request.status === "COMPLETED";
  const isCancelled = request.status === "CANCELLED";

  return (
    <div className="min-h-screen bg-slate-50 pb-16">
      {confirmationPopup}
      <Navbar />
      <div className="max-w-4xl mx-auto py-8 px-4 sm:px-6 lg:px-8 space-y-6">
        {/* Navigation Breadcrumb & Group Context */}
        <div className="flex flex-col sm:flex-row items-start sm:items-center justify-between gap-3">
          <Link
            to="/billing-sharing"
            className="inline-flex items-center gap-1.5 text-xs font-semibold text-slate-600 hover:text-indigo-600 transition-colors"
          >
            <ArrowLeft className="w-4 h-4" />
            <span>Quay lại trang chủ</span>
          </Link>

          {request?.groupName && (
            <div className="flex items-center gap-2">
              <span className="text-xs font-medium text-slate-500">Nhóm:</span>
              <span className="px-2.5 py-1 text-xs font-bold border border-slate-200 rounded-xl bg-white text-slate-800 shadow-2xs">
                {request.groupName}
              </span>
            </div>
          )}
        </div>

        {/* Alerts */}
        {error && (
          <div className="p-4 rounded-xl bg-red-50 border border-red-200 text-red-700 text-xs flex items-center gap-2">
            <AlertCircle className="w-4 h-4 shrink-0" />
            <span>{error}</span>
          </div>
        )}
        {successMsg && (
          <div className="p-4 rounded-xl bg-emerald-50 border border-emerald-200 text-emerald-700 text-xs flex items-center gap-2">
            <CheckCircle2 className="w-4 h-4 shrink-0" />
            <span>{successMsg}</span>
          </div>
        )}

        {/* Header Card */}
        <div className="bg-white p-6 rounded-2xl shadow-xs border border-slate-200 flex flex-col md:flex-row items-start md:items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="w-12 h-12 rounded-xl bg-indigo-600 text-white flex items-center justify-center shadow-xs shrink-0">
              <Receipt className="w-6 h-6" />
            </div>
            <div>
              <div className="flex items-center gap-2">
                <h1 className="text-xl font-bold text-slate-900">Chi Tiết Yêu Cầu Thanh Toán</h1>
                {request.groupName && (
                  <span className="text-xs font-semibold px-2 py-0.5 rounded-md bg-indigo-50 text-indigo-700 border border-indigo-100">
                    {request.groupName}
                  </span>
                )}
              </div>
              <p className="text-xs text-slate-500 mt-0.5">
                {request.transactionTitle
                  ? `${request.transactionTitle} • Đối soát bù trừ công nợ & thanh toán`
                  : "Xem lại chi tiết giao dịch, số tiền cần chuyển và đối soát bù trừ công nợ"}
              </p>
            </div>
          </div>

          {/* Amount & Status Badge */}
          <div className="flex flex-col md:items-end gap-1.5 shrink-0">
            <div className="flex items-baseline gap-1 text-slate-900">
              <span className="text-2xl font-extrabold text-slate-900 tracking-tight">
                {Number(request.amount).toLocaleString("vi-VN")}
              </span>
              <span className="text-xs font-bold text-slate-500">VND</span>
            </div>
            <div>
              {isPending && (
                <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-bold bg-amber-50 text-amber-700 border border-amber-200">
                  <Clock className="w-3.5 h-3.5" />
                  <span>Chờ chuyển tiền (PENDING)</span>
                </span>
              )}
              {isWaitingApprove && (
                <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-bold bg-blue-50 text-blue-700 border border-blue-200">
                  <Clock className="w-3.5 h-3.5" />
                  <span>Chờ chủ nợ xác nhận (WAITING_APPROVE)</span>
                </span>
              )}
              {isCancelled && (
                <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-bold bg-slate-100 text-slate-600 border border-slate-200">
                  <XCircle className="w-3.5 h-3.5" />
                  <span>Đã hủy, không cần thanh toán (CANCELLED)</span>
                </span>
              )}
              {isCompleted && (
                <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-bold bg-emerald-50 text-emerald-700 border border-emerald-200">
                  <CheckCircle2 className="w-3.5 h-3.5" />
                  <span>Đã thanh toán hoàn tất (COMPLETED)</span>
                </span>
              )}
            </div>
          </div>
        </div>

        {/* Main Details Card */}
        <div className="bg-white p-6 rounded-2xl shadow-xs border border-slate-200 space-y-6">
            {/* Participants */}
            <div className="grid grid-cols-2 gap-3 p-3 bg-slate-50 rounded-xl border border-slate-200 text-xs">
              <div>
                <span className="text-slate-400 block">Người cần chuyển (Người nợ):</span>
                <span className="font-bold text-slate-800 text-sm">{request.debtor?.fullName}</span>
              </div>
              <div>
                <span className="text-slate-400 block">Người nhận tiền (Chủ nợ):</span>
                <span className="font-bold text-slate-800 text-sm">{request.creditor?.fullName}</span>
              </div>
            </div>

            {/* Vì sao A chuyển cho B: từng khoản cộng/trừ, mở ra xem danh sách hóa đơn */}
            {request.breakdown && (
              <TransferBreakdown
                breakdown={request.breakdown}
                from={isDebtor ? "Bạn" : request.debtor?.fullName || "Người nợ"}
                to={isCreditor ? "Bạn" : request.creditor?.fullName || "Người nhận"}
                amount={request.amount}
                viewerIsReceiver={isCreditor}
              />
            )}

            {/* Note & Description */}
            <div className="p-3 bg-slate-50/50 rounded-xl border border-slate-200 text-xs space-y-1">
              <span className="text-slate-400 block">Ghi chú giao dịch:</span>
              <p className="font-medium text-slate-800">{request.note || "Không có ghi chú"}</p>
            </div>

            {/* QR Code & Banking Section (If Pending or Waiting) */}
            {(isPending || isWaitingApprove) && request.qrUrl && (
              <div className="p-4 bg-slate-50 rounded-xl border border-slate-200 text-center space-y-3">
                <span className="text-xs font-bold text-slate-700 block">Mã VietQR Thanh Toán</span>
                <img
                  src={request.qrUrl}
                  alt="VietQR"
                  className="w-52 h-52 mx-auto rounded-lg shadow-xs border border-slate-200"
                />
                <p className="text-[11px] text-slate-500">
                  Mở ứng dụng ngân hàng và quét mã để tự động điền đúng số tiền và nội dung chuyển khoản.
                </p>
              </div>
            )}

            {/* Context Messages based on User Role and Status */}
            {isWaitingApprove && isDebtor && (
              <div className="p-3 bg-blue-50 border border-blue-200 rounded-xl text-xs text-blue-800 flex items-center gap-2">
                <CheckCircle2 className="w-4 h-4 text-blue-600 shrink-0" />
                <span>
                  Bạn đã bấm xác nhận chuyển tiền. Đang chờ chủ nợ <strong>{request.creditor?.fullName}</strong> kiểm tra tài khoản và duyệt. <strong>Bạn không cần chuyển tiền lại</strong>.
                </span>
              </div>
            )}

            {isWaitingApprove && isCreditor && (
              <div className="p-3 bg-amber-50 border border-amber-200 rounded-xl text-xs text-amber-800 flex items-center gap-2">
                <AlertCircle className="w-4 h-4 text-amber-600 shrink-0" />
                <span>
                  Người nợ <strong>{request.debtor?.fullName}</strong> đã báo đã chuyển khoản. Vui lòng kiểm tra tài khoản ngân hàng và chọn <strong>Duyệt</strong> hoặc <strong>Từ chối</strong> bên dưới.
                </span>
              </div>
            )}

            {/* Action Buttons */}
            <div className="pt-2 space-y-2">
              {isPending && (isDebtor || isAdmin) && (
                <button
                  onClick={handleConfirmPaid}
                  disabled={actionLoading}
                  className="w-full py-3 bg-indigo-600 hover:bg-indigo-700 active:bg-indigo-800 text-white font-bold text-sm rounded-xl shadow-xs transition-colors cursor-pointer disabled:opacity-50 flex items-center justify-center gap-2"
                >
                  <CheckCircle2 className="w-4 h-4" />
                  <span>{actionLoading ? "Đang xử lý..." : "Tôi đã chuyển tiền"}</span>
                </button>
              )}

              {isWaitingApprove && (isCreditor || isAdmin) && (
                <div className="grid grid-cols-2 gap-3">
                  <button
                    onClick={handleApprove}
                    disabled={actionLoading}
                    className="py-2.5 bg-emerald-600 hover:bg-emerald-700 text-white font-bold text-xs rounded-xl shadow-xs transition-colors cursor-pointer disabled:opacity-50 flex items-center justify-center gap-1.5"
                  >
                    <UserCheck className="w-4 h-4" />
                    <span>Duyệt nhận tiền</span>
                  </button>
                  <button
                    onClick={handleReject}
                    disabled={actionLoading}
                    className="py-2.5 bg-red-600 hover:bg-red-700 text-white font-bold text-xs rounded-xl shadow-xs transition-colors cursor-pointer disabled:opacity-50 flex items-center justify-center gap-1.5"
                  >
                    <XCircle className="w-4 h-4" />
                    <span>Từ chối</span>
                  </button>
                </div>
              )}
            </div>
          </div>
        </div>
      </div>
  );
}
