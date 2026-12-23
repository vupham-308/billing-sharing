import React, { useState } from "react";
import { groupApi } from "../services/api";

const types = {
  INVOICE_DIGEST: "Tổng hợp hóa đơn mới",
  STATEMENT: "Sao kê chi tiêu và thông báo nhận tiền",
  DEBT_REMINDER: "Nhắc thanh toán hằng ngày",
  PAYMENT_CONFIRMED: "Người nợ xác nhận đã chuyển tiền",
  PAYMENT_APPROVED: "Thanh toán được duyệt",
  PAYMENT_REJECTED: "Thanh toán bị từ chối",
  PAYMENT_CANCELLED: "Yêu cầu thanh toán bị hủy",
};

export default function GroupEmailSettings({ group, embedded = false, onSaved }) {
  const [open, setOpen] = useState(false);
  const [disabled, setDisabled] = useState(group.disabledEmailTypes || []);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  async function save() {
    setBusy(true); setMessage("");
    try {
      const updated = await groupApi.updateEmailSettings(group.id, { disabledEmailTypes: disabled });
      setDisabled(updated.disabledEmailTypes || []);
      onSaved?.({ disabledEmailTypes: updated.disabledEmailTypes || [] });
      setMessage("Đã lưu cài đặt email.");
    } catch (error) { setMessage(error.response?.data?.message || "Không thể lưu cài đặt email."); }
    finally { setBusy(false); }
  }
  return <div onClick={(e) => e.stopPropagation()} className="mt-3 border-t border-slate-100 pt-3">
    {!embedded && <button type="button" aria-expanded={open} onClick={() => setOpen(!open)} className="text-xs font-semibold text-indigo-700">Cài đặt email</button>}
    {(embedded || open) && <div className="mt-3 space-y-3 text-sm">
      <p className="text-xs text-slate-500">Áp dụng cho email mới của tất cả thành viên trong nhóm. Email đã xếp hàng vẫn có thể được gửi. Thông báo hóa đơn mới hiện đang tạm dừng trên hệ thống.</p>
      {Object.entries(types).map(([type, label]) => <label key={type} className="flex items-center justify-between gap-3">
        <span>{label}</span><input type="checkbox" checked={!disabled.includes(type)} disabled={busy}
          onChange={(e) => { setMessage(""); setDisabled(e.target.checked ? disabled.filter((t) => t !== type) : [...disabled, type]); }} />
      </label>)}
      <button type="button" disabled={busy} onClick={save} className="px-3 py-2 rounded-lg bg-indigo-600 text-white text-xs font-semibold disabled:opacity-50">{busy ? "Đang lưu..." : "Lưu cài đặt email"}</button>
      {message && <p role="status" className="text-xs">{message}</p>}
    </div>}
  </div>;
}
