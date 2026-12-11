import React, { useEffect, useState } from "react";
import { NavLink } from "react-router-dom";
import Navbar from "../Navbar";

export const money = (value) => `${Number(value || 0).toLocaleString("vi-VN")} đ`;
export const date = (value) => (value ? new Date(value).toLocaleString("vi-VN") : "—");
export const errorMessage = (err, fallback) => err?.response?.data?.message || fallback;

export const ADMIN_LINKS = [
  { to: "/admin/reconciliation", label: "Đối soát" },
  { to: "/admin/payment-requests", label: "Yêu cầu thanh toán" },
  { to: "/admin/transactions", label: "Hóa đơn" },
  { to: "/admin/statements", label: "Kỳ sao kê" },
  { to: "/admin/users", label: "Người dùng" },
  { to: "/admin/audit-logs", label: "Nhật ký" },
  { to: "/admin/outbox", label: "Email Outbox" },
];

export function AdminNav() {
  return (
    <nav aria-label="Quản trị" className="flex gap-1 overflow-x-auto -mx-4 px-4 sm:mx-0 sm:px-0 pb-1 text-sm font-semibold">
      {ADMIN_LINKS.map((link) => (
        <NavLink key={link.to} to={link.to}
          className={({ isActive }) => `whitespace-nowrap rounded-lg px-3 py-2 ${isActive ? "bg-purple-100 text-purple-800" : "text-slate-600 hover:bg-slate-100 hover:text-purple-700"}`}>
          {link.label}
        </NavLink>
      ))}
    </nav>
  );
}

export function AdminPage({ title, description, actions, children }) {
  return (
    <div className="min-h-screen bg-slate-50 pb-16">
      <Navbar />
      <main className="max-w-7xl mx-auto px-4 sm:px-6 py-8 space-y-6">
        <AdminNav />
        <div className="bg-white border border-slate-200 rounded-2xl p-6 flex flex-wrap justify-between gap-4">
          <div>
            <h1 className="text-xl font-bold text-slate-900">{title}</h1>
            {description && <p className="text-sm text-slate-500 mt-1 max-w-3xl">{description}</p>}
          </div>
          {actions && <div className="flex flex-wrap items-start gap-2">{actions}</div>}
        </div>
        {children}
      </main>
    </div>
  );
}

const STATUS = {
  PENDING: ["Chờ thanh toán", "bg-amber-50 text-amber-700"],
  WAITING_APPROVE: ["Chờ xác nhận", "bg-sky-50 text-sky-700"],
  COMPLETED: ["Đã hoàn tất", "bg-emerald-50 text-emerald-700"],
  CANCELLED: ["Đã hủy", "bg-slate-100 text-slate-500 line-through"],
  MISSING: ["Không còn tồn tại", "bg-rose-50 text-rose-700"],
};

export function StatusBadge({ status }) {
  const [label, cls] = STATUS[status] || [status || "—", "bg-slate-100 text-slate-600"];
  return <span className={`inline-block rounded-lg px-2 py-1 text-xs font-semibold whitespace-nowrap ${cls}`}>{label}</span>;
}

export function Pager({ page, totalPages, onChange }) {
  return (
    <div className="flex items-center justify-between sm:justify-end gap-3 text-sm">
      <button disabled={page === 0} onClick={() => onChange(page - 1)} className="px-3 py-2 rounded-lg border bg-white disabled:opacity-40">Trang trước</button>
      <span>Trang {totalPages ? page + 1 : 0} / {totalPages}</span>
      <button disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)} className="px-3 py-2 rounded-lg border bg-white disabled:opacity-40">Trang sau</button>
    </div>
  );
}

/**
 * Hộp thoại xác nhận thao tác đổi dữ liệu tiền: bắt buộc nhập lý do (ghi vào nhật ký).
 * onConfirm(reason) trả Promise; lỗi được hiện trong hộp thoại.
 */
export function ReasonDialog({ title, children, confirmLabel = "Xác nhận", danger = false, onConfirm, onClose }) {
  const [reason, setReason] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  useEffect(() => {
    const onKey = (event) => { if (event.key === "Escape" && !saving) onClose(); };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose, saving]);
  const submit = async (event) => {
    event.preventDefault();
    if (reason.trim().length < 3) { setError("Vui lòng nhập lý do (ít nhất 3 ký tự)."); return; }
    setSaving(true); setError("");
    try { await onConfirm(reason.trim()); }
    catch (err) { setError(errorMessage(err, "Không thể thực hiện thao tác. Vui lòng thử lại.")); setSaving(false); }
  };
  return (
    <div className="fixed inset-0 bg-slate-900/50 z-50 flex items-end sm:items-center justify-center p-0 sm:p-4">
      <section role="dialog" aria-modal="true" aria-labelledby="reason-dialog-title"
        className="bg-white rounded-t-2xl sm:rounded-2xl shadow-xl w-full max-w-lg max-h-[90dvh] overflow-y-auto p-4 sm:p-6 pb-[calc(1rem+env(safe-area-inset-bottom))] sm:pb-6">
        <form onSubmit={submit} className="space-y-4">
          <h2 id="reason-dialog-title" className="text-lg font-bold">{title}</h2>
          <div className="text-sm text-slate-600 space-y-2">{children}</div>
          <label className="block text-sm font-medium">Lý do (ghi vào nhật ký)
            <textarea autoFocus maxLength={1000} rows={3} value={reason}
              onChange={(e) => setReason(e.target.value)} className="block w-full border rounded-lg p-2 mt-1" />
          </label>
          {error && <p role="alert" className="text-sm text-rose-700">{error}</p>}
          <div className="flex justify-end gap-3">
            <button type="button" disabled={saving} onClick={onClose} className="border rounded-lg px-4 py-2">Hủy</button>
            <button disabled={saving} className={`rounded-lg px-4 py-2 text-white disabled:opacity-50 ${danger ? "bg-rose-600" : "bg-indigo-600"}`}>
              {saving ? "Đang xử lý..." : confirmLabel}
            </button>
          </div>
        </form>
      </section>
    </div>
  );
}

/** Tải dữ liệu với trạng thái loading/error; reload() để tải lại. */
export function useLoader(load, deps) {
  const [state, setState] = useState({ loading: true, error: "", data: null });
  const [revision, setRevision] = useState(0);
  useEffect(() => {
    let active = true;
    setState((prev) => ({ ...prev, loading: true, error: "" }));
    load().then((data) => { if (active) setState({ loading: false, error: "", data }); })
      .catch((err) => { if (active) setState({ loading: false, error: errorMessage(err, "Không thể tải dữ liệu. Bấm Làm mới để thử lại."), data: null }); });
    return () => { active = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, revision]);
  return { ...state, reload: () => setRevision((v) => v + 1) };
}
