import React, { useEffect, useState } from "react";
import { transactionApi, groupApi } from "../../services/api";

export default function EditOwnTransactionModal({ transactionId, onClose, onSaved }) {
  const [draft, setDraft] = useState(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let active = true;
    async function load() {
      try {
        const tx = await transactionApi.getTransaction(transactionId);
        const members = await groupApi.getMembers(tx.groupId);
        if (!active) return;
        const existing = tx.sharingMembers || [];
        const ids = new Set(existing.map((s) => s.userId));
        setDraft({ ...tx, payerId: tx.payer.id, sharingMembers: [
          ...existing, ...members.filter((m) => !ids.has(m.userId)).map((m) => ({
            userId: m.userId, fullName: m.fullName, shareAmount: 0, isPaid: m.userId === tx.payer.id,
          })),
        ] });
      } catch (e) { if (active) setError(e.response?.data?.message || "Không thể tải hóa đơn. Vui lòng thử lại."); }
    }
    load();
    return () => { active = false; };
  }, [transactionId, retry]);
  function change(index, key, value) {
    setDraft((prev) => ({ ...prev, sharingMembers: prev.sharingMembers.map((s, i) => i === index ? { ...s, [key]: value } : s) }));
  }
  const sum = draft?.sharingMembers.reduce((total, s) => total + Number(s.shareAmount || 0), 0);
  async function save(e) {
    e.preventDefault(); setBusy(true); setError("");
    try {
      await transactionApi.update(transactionId, { title: draft.title.trim(), totalAmount: Number(draft.totalAmount),
        sharingMembers: draft.sharingMembers.filter((s) => s.id || Number(s.shareAmount) > 0).map((s) => ({
          ...(s.id ? { id: s.id } : { userId: s.userId }), shareAmount: Number(s.shareAmount), isPaid: Boolean(s.isPaid),
        })),
      });
      onSaved();
    } catch (e) { setError(e.response?.data?.message || "Không thể lưu hóa đơn."); }
    finally { setBusy(false); }
  }
  return <div className="fixed inset-0 z-50 bg-slate-900/50 flex items-center justify-center p-4">
    <section role="dialog" aria-modal="true" aria-labelledby="own-edit-title" className="bg-white rounded-2xl p-5 w-full max-w-2xl max-h-[90dvh] overflow-y-auto">
      <form onSubmit={save} className="space-y-4">
        <h2 id="own-edit-title" className="font-bold text-lg">Sửa hóa đơn của bạn</h2>
        {!draft && !error && <p role="status">Đang tải hóa đơn...</p>}
        {draft && <>
          <label className="block text-sm">Tên hóa đơn<input required maxLength={255} value={draft.title} onChange={(e) => setDraft({ ...draft, title: e.target.value })} className="block w-full border rounded-lg p-2 mt-1" /></label>
          <label className="block text-sm">Tổng tiền<input required type="number" min="0" step="1" value={draft.totalAmount} onChange={(e) => setDraft({ ...draft, totalAmount: e.target.value })} className="block w-full border rounded-lg p-2 mt-1" /></label>
          <h3 className="font-semibold text-sm">Phần chia và trạng thái</h3>
          {draft.sharingMembers.map((s, i) => <div key={s.id || s.userId} className="border rounded-xl p-3 grid sm:grid-cols-2 gap-3">
            <label className="text-sm">{s.fullName}<input required type="number" min="0" step="1" value={s.shareAmount} onChange={(e) => change(i, "shareAmount", e.target.value)} className="block w-full border rounded-lg p-2 mt-1" /></label>
            <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={Boolean(s.isPaid)} disabled={s.userId === draft.payerId} onChange={(e) => change(i, "isPaid", e.target.checked)} />Đã trả: {s.fullName}</label>
          </div>)}
          <p className="text-xs text-slate-500">Tổng phần chia: {sum.toLocaleString("vi-VN")} đ. Số dư sẽ được tính lại sau khi lưu. Hóa đơn đang chờ thanh toán hoặc đã có lịch sử thanh toán sẽ được kiểm tra trước khi cập nhật.</p>
          {sum !== Number(draft.totalAmount) && <p role="alert" className="text-sm text-rose-700">Tổng phần chia phải bằng tổng hóa đơn.</p>}
        </>}
        {error && <p role="alert" className="text-rose-700">{error} {!draft && <button type="button" className="underline" onClick={() => { setError(""); setRetry((v) => v + 1); }}>Thử lại</button>}</p>}
        <div className="flex justify-end gap-3">
          <button type="button" disabled={busy} onClick={onClose} className="border rounded-lg px-4 py-2">Hủy</button>
          <button disabled={busy || !draft || sum !== Number(draft.totalAmount)} className="bg-indigo-600 text-white rounded-lg px-4 py-2 disabled:opacity-50">{busy ? "Đang lưu..." : "Lưu thay đổi"}</button>
        </div>
      </form>
    </section>
  </div>;
}
