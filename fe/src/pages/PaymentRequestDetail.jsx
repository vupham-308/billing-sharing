import React, { useState, useEffect } from "react";
import { useParams, Link } from "react-router-dom";
import { ArrowLeft, ChevronDown } from "lucide-react";
import { useAuth } from "../context/AuthContext";
import { paymentRequestApi } from "../services/api";
import { PageBody } from "../components/layout/AppShell";
import { formatMoney, formatDate } from "../utils/formatters";
import { breakdownLines } from "../utils/breakdownLines";

export default function PaymentRequestDetail() {
  const { id } = useParams();
  const { user } = useAuth();

  const [request, setRequest] = useState(null);
  const [loading, setLoading] = useState(true);
  const [actionLoading, setActionLoading] = useState(false);
  const [error, setError] = useState("");
  const [successMsg, setSuccessMsg] = useState("");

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

  const handleConfirmPaid = async () => {
    if (!window.confirm("Bạn xác nhận đã chuyển tiền thành công cho chủ nợ?")) return;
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
    if (!window.confirm("Bạn xác nhận đã nhận được tiền từ người nợ?")) return;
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
    if (!window.confirm("Bạn có chắc muốn từ chối yêu cầu thanh toán này và yêu cầu người nợ chuyển lại?")) return;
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
      <PageBody>
        <p role="status" className="text-sm text-muted">Đang tải khoản chuyển...</p>
      </PageBody>
    );
  }

  if (error && !request) {
    return (
      <PageBody>
        <div className="bg-white rounded-[20px] p-8 max-w-md mx-auto text-center">
          <h1 className="m-0 text-lg font-bold">Không mở được khoản chuyển này</h1>
          <p className="m-0 mt-2 text-sm text-muted">{error}</p>
          <Link to="/" className="mt-5 inline-flex h-11 px-5 rounded-xl bg-ink text-lime font-bold items-center no-underline">Về Tổng quan</Link>
        </div>
      </PageBody>
    );
  }

  const isDebtor = user?.id === request.debtor?.id;
  const isCreditor = user?.id === request.creditor?.id;
  const isAdmin = user?.role === "ADMIN";

  const isPending = request.status === "PENDING";
  const isWaitingApprove = request.status === "WAITING_APPROVE";
  const isCompleted = request.status === "COMPLETED";
  const isCancelled = request.status === "CANCELLED";

  const nameOf = (person) => (person?.id === user?.id ? "Bạn" : person?.fullName || "Thành viên");
  const from = nameOf(request.debtor);
  const to = nameOf(request.creditor);
  const lines = breakdownLines(request.breakdown, from, to, request.amount);
  const status = isPending
    ? { text: "Chưa chuyển", cls: "bg-[#FDECEC] text-debt" }
    : isWaitingApprove
    ? { text: "Chờ xác nhận", cls: "bg-[#F0F1F4] text-ink" }
    : isCompleted
    ? { text: "Đã xong", cls: "bg-[#EDE7FE] text-[#5B21B6]" }
    : { text: "Đã hủy", cls: "bg-[#F0F1F4] text-muted" };

  return (
    <PageBody>
      <Link to="/" className="inline-flex items-center gap-1.5 h-10 text-sm font-semibold text-ink no-underline">
        <ArrowLeft className="w-4 h-4" /> Tổng quan
      </Link>

      <section aria-label="Khoản chuyển" className="mt-2 bg-ink text-white rounded-[24px] p-5 lg:p-7 flex flex-wrap items-end justify-between gap-4">
        <div className="min-w-0">
          <p className="m-0 text-sm text-[#A9AEB8]">{request.groupName}{request.periodTitle ? ` · ${request.periodTitle}` : ""}</p>
          <h1 className="m-0 mt-1 text-[22px] lg:text-[26px] font-bold">{from} → {to}</h1>
        </div>
        <div className="flex flex-col items-end gap-2">
          <span className={`num text-[32px] lg:text-[40px] font-extrabold tracking-tight ${isCompleted || isCancelled ? "text-white" : isDebtor ? "text-coral" : "text-lime"}`}>
            {formatMoney(request.amount)}
          </span>
          <span className={`text-xs font-bold px-2.5 py-1 rounded-full ${status.cls}`}>{status.text}</span>
        </div>
      </section>

      {error && <p role="alert" className="mt-4 mb-0 p-3 rounded-xl bg-[#FDECEC] text-debt text-sm">{error}</p>}
      {successMsg && <p role="status" className="mt-4 mb-0 p-3 rounded-xl bg-[#EDE7FE] text-[#5B21B6] text-sm">{successMsg}</p>}

      <div className="mt-4 grid gap-4 lg:grid-cols-[minmax(0,1fr)_360px] items-start">
        <section aria-label="Số tiền gồm những gì" className="bg-white rounded-[20px] overflow-hidden min-w-0">
          <h2 className="m-0 px-5 pt-5 pb-3 text-lg font-bold">Vì sao là {formatMoney(request.amount)}</h2>
          {lines.length === 0 ? (
            <p className="m-0 px-5 pb-5 text-sm text-muted">{request.transactionTitle || "Không có chi tiết."}</p>
          ) : (
            <ul className="list-none m-0 p-0">
              {lines.map((line, i) => <BreakdownLine key={i} line={line} defaultOpen={i === 0} />)}
            </ul>
          )}
          <div className="flex items-center justify-between px-5 py-4 bg-canvas border-t border-line">
            <span className="font-bold">{isCreditor ? "Bạn được nhận" : `${from} cần chuyển`}</span>
            <span className={`num text-lg font-extrabold ${isCreditor ? "text-incoming" : "text-debt"}`}>{formatMoney(request.amount)}</span>
          </div>
          {(request.breakdown?.nettingDetailNote || request.note) && (
            <p className="m-0 mx-5 my-4 p-3 rounded-xl bg-canvas text-sm leading-relaxed text-[#2A2F38]">
              {request.breakdown?.nettingDetailNote || request.note}
            </p>
          )}
        </section>

        <aside className="flex flex-col gap-4">
          {(isPending || isWaitingApprove) && request.qrUrl && (isDebtor || isAdmin) && (
            <section aria-label="Mã QR chuyển khoản" className="bg-white rounded-[20px] p-5 text-center">
              <img src={request.qrUrl} alt={`Mã VietQR chuyển ${formatMoney(request.amount)} cho ${to}`} className="w-full max-w-[240px] aspect-square mx-auto rounded-xl border border-line" />
              <p className="m-0 mt-3 text-sm text-muted">Quét bằng app ngân hàng, số tiền và nội dung đã điền sẵn.</p>
            </section>
          )}

          <section aria-label="Trạng thái" className="bg-white rounded-[20px] p-5 flex flex-col gap-3">
            <ol className="list-none m-0 p-0 flex flex-col gap-3 text-sm">
              <Step done label="Chốt sổ, tạo khoản chuyển" time={request.createdAt} />
              <Step done={!!request.debtorConfirmedAt || isCompleted} label={`${from} báo đã chuyển`} time={request.debtorConfirmedAt} />
              <Step done={isCompleted} label={`${to} xác nhận đã nhận`} time={request.completedAt} />
            </ol>

            {isWaitingApprove && isDebtor && (
              <p className="m-0 text-sm text-muted">Đang chờ {to} kiểm tra tài khoản. Bạn không cần chuyển lại.</p>
            )}
            {isWaitingApprove && isCreditor && (
              <p className="m-0 text-sm text-ink">{from} báo đã chuyển. Kiểm tra tài khoản ngân hàng rồi xác nhận giúp.</p>
            )}
            {isCancelled && <p className="m-0 text-sm text-muted">Khoản này đã được hủy, không cần chuyển.</p>}

            {isPending && (isDebtor || isAdmin) && (
              <button type="button" onClick={handleConfirmPaid} disabled={actionLoading} className="h-[52px] rounded-[14px] bg-ink text-lime font-bold cursor-pointer disabled:opacity-50">
                {actionLoading ? "Đang gửi..." : "Tôi đã chuyển khoản"}
              </button>
            )}
            {isWaitingApprove && (isCreditor || isAdmin) && (
              <div className="grid grid-cols-2 gap-2">
                <button type="button" onClick={handleApprove} disabled={actionLoading} className="h-12 rounded-xl bg-ink text-white font-semibold cursor-pointer disabled:opacity-50">Đã nhận</button>
                <button type="button" onClick={handleReject} disabled={actionLoading} className="h-12 rounded-xl bg-[#F0F1F4] text-ink font-semibold cursor-pointer disabled:opacity-50">Chưa nhận</button>
              </div>
            )}
          </section>
        </aside>
      </div>
    </PageBody>
  );
}

function Step({ done, label, time }) {
  return (
    <li className="flex items-start gap-3">
      <span aria-hidden="true" className={`mt-0.5 w-5 h-5 rounded-full shrink-0 ${done ? "bg-ink" : "border-2 border-[#D7DAE0]"}`} />
      <span className="flex-1 min-w-0">
        <span className={`block ${done ? "font-semibold text-ink" : "text-muted"}`}>{label}</span>
        {time && <span className="block text-xs text-muted">{formatDate(time)}</span>}
      </span>
    </li>
  );
}

function BreakdownLine({ line, defaultOpen }) {
  const [open, setOpen] = useState(defaultOpen);
  const value = `${line.sign < 0 ? "−" : ""}${formatMoney(line.amount)}`;
  const amountCls = line.sign < 0 ? "text-incoming" : "text-ink";
  if (!line.items.length) {
    return (
      <li className="flex items-center gap-3 px-5 py-3.5 border-t border-line">
        <span className="flex-1 min-w-0 text-[15px]">{line.label}</span>
        <span className={`num font-bold ${amountCls}`}>{value}</span>
      </li>
    );
  }
  return (
    <li className="border-t border-line">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        aria-expanded={open}
        className="w-full flex items-center gap-3 px-5 py-3.5 text-left bg-transparent cursor-pointer"
      >
        <span className="flex-1 min-w-0">
          <span className="block text-[15px] font-semibold">{line.label}</span>
          <span className="block text-[13px] text-muted">{open ? "Thu gọn" : `Xem ${line.items.length} hóa đơn`}</span>
        </span>
        <span className={`num font-bold ${amountCls}`}>{value}</span>
        <ChevronDown aria-hidden="true" className={`w-4 h-4 text-muted shrink-0 transition-transform ${open ? "rotate-180" : ""}`} />
      </button>
      {open && (
        <ul className="list-none m-0 mx-5 mb-3 px-3 py-0.5 rounded-xl bg-canvas">
          {line.items.map((item, i) => (
            <li key={item.transactionId || i} className={`flex items-center gap-3 py-2.5 text-sm ${i ? "border-t border-[#E2E4E9]" : ""}`}>
              <span className="flex-1 min-w-0">{item.transactionTitle}</span>
              <span className="num text-[#555A66]">{formatMoney(item.amount)}</span>
            </li>
          ))}
        </ul>
      )}
    </li>
  );
}
