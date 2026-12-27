import React, { useEffect, useState } from "react";
import { CircleAlert, Info, LoaderCircle, Receipt, X } from "lucide-react";
import { transactionApi, groupApi } from "../../services/api";

const inputClass = "h-11 w-full min-w-0 rounded-xl border border-slate-300 bg-white px-3 text-base text-slate-900 transition-colors hover:border-slate-400 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/20 sm:text-sm";
const memberColumns = "grid grid-cols-[minmax(0,1fr)_5.5rem] items-center gap-x-3 sm:grid-cols-[minmax(0,1fr)_8.5rem_7rem]";
const buttonFocus = "focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500";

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
  const sharesMatch = draft && sum === Number(draft.totalAmount);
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
  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center bg-slate-950/50 backdrop-blur-xs sm:items-center sm:p-4">
      <section role="dialog" aria-modal="true" aria-labelledby="own-edit-title"
        className="flex max-h-[94dvh] w-full max-w-xl flex-col overflow-hidden rounded-t-3xl border border-slate-200 bg-white shadow-2xl sm:max-h-[90dvh] sm:rounded-3xl">
        <header className="flex shrink-0 items-center gap-3 border-b border-slate-200 bg-slate-50/80 px-4 py-3.5 sm:px-6 sm:py-4">
          <span className="grid size-10 shrink-0 place-items-center rounded-xl bg-indigo-100 text-indigo-700">
            <Receipt className="size-5" aria-hidden="true" />
          </span>
          <h2 id="own-edit-title" className="min-w-0 flex-1 text-lg font-bold tracking-tight text-slate-900 sm:text-xl">
            Sửa hóa đơn của bạn
          </h2>
          <button type="button" aria-label="Đóng" disabled={busy} onClick={onClose}
            className={`grid size-11 shrink-0 cursor-pointer place-items-center rounded-xl text-slate-500 transition-colors hover:bg-slate-200/70 hover:text-slate-800 disabled:cursor-not-allowed disabled:opacity-50 ${buttonFocus}`}>
            <X className="size-5" aria-hidden="true" />
          </button>
        </header>

        <form onSubmit={save} className="flex min-h-0 flex-1 flex-col">
          <div className="min-h-0 flex-1 space-y-5 overflow-y-auto overscroll-contain p-4 sm:p-6">
            {!draft && !error && (
              <p role="status" className="flex items-center justify-center gap-2 py-7 text-sm text-slate-600">
                <LoaderCircle className="size-4 animate-spin text-indigo-600 motion-reduce:animate-none" aria-hidden="true" />
                Đang tải hóa đơn...
              </p>
            )}
            {draft && (
              <>
                <div className="grid gap-3 sm:grid-cols-[minmax(0,1fr)_10rem] sm:gap-4">
                  <label className="block min-w-0 space-y-1.5 text-sm font-semibold text-slate-700">
                    <span className="block">Tên hóa đơn</span>
                    <input required maxLength={255} value={draft.title} className={`${inputClass} font-normal`}
                      onChange={(e) => setDraft({ ...draft, title: e.target.value })} />
                  </label>
                  <label className="block min-w-0 space-y-1.5 text-sm font-semibold text-slate-700">
                    <span className="block">Tổng tiền</span>
                    <span className="relative block">
                      <input required type="number" min="0" step="1" inputMode="numeric" value={draft.totalAmount}
                        className={`${inputClass} pr-9 text-right tabular-nums`}
                        onChange={(e) => setDraft({ ...draft, totalAmount: e.target.value })} />
                      <span aria-hidden="true" className="pointer-events-none absolute inset-y-0 right-3 flex items-center text-slate-500">₫</span>
                    </span>
                  </label>
                </div>

                <div>
                  <h3 className="mb-2.5 text-sm font-bold text-slate-900">Phần chia và trạng thái</h3>
                  <div className="overflow-hidden rounded-2xl border border-slate-200">
                    <div aria-hidden="true" className={`${memberColumns} hidden bg-slate-50 px-3.5 py-2 text-xs font-semibold text-slate-600 sm:grid`}>
                      <span>Thành viên</span>
                      <span className="text-right">Phần chia</span>
                      <span className="text-center">Trạng thái</span>
                    </div>
                    <ul className="divide-y divide-slate-100 sm:border-t sm:border-slate-200">
                      {draft.sharingMembers.map((share, index) => {
                        const isPayer = share.userId === draft.payerId;
                        const amountId = `own-edit-share-${index}`;
                        return (
                          <li key={share.id || share.userId} className={`${memberColumns} gap-y-2 px-3.5 py-2.5`}>
                            <div className="col-span-2 min-w-0 sm:col-span-1">
                              <label htmlFor={amountId} className="block wrap-break-word text-sm font-semibold text-slate-800">{share.fullName}</label>
                              {isPayer && <span className="block text-xs text-slate-500">Người trả hóa đơn</span>}
                            </div>
                            <div className="relative min-w-0">
                              <input id={amountId} required type="number" min="0" step="1" inputMode="numeric" value={share.shareAmount}
                                className={`${inputClass} pr-9 text-right tabular-nums`}
                                onChange={(e) => change(index, "shareAmount", e.target.value)} />
                              <span aria-hidden="true" className="pointer-events-none absolute inset-y-0 right-3 flex items-center text-sm text-slate-500">₫</span>
                            </div>
                            <label className={`flex min-h-10 items-center justify-center gap-1.5 rounded-lg px-2 text-xs font-semibold whitespace-nowrap
                              ${share.isPaid ? "bg-emerald-50 text-emerald-800" : "bg-slate-100 text-slate-700"}
                              ${isPayer ? "" : "cursor-pointer hover:ring-1 hover:ring-indigo-300"}`}>
                              <input type="checkbox" aria-label={`Đã trả: ${share.fullName}`} checked={Boolean(share.isPaid)} disabled={isPayer}
                                onChange={(e) => change(index, "isPaid", e.target.checked)}
                                className={`size-4 shrink-0 accent-emerald-700 ${buttonFocus}`} />
                              {share.isPaid ? "Đã trả" : "Chưa trả"}
                            </label>
                          </li>
                        );
                      })}
                    </ul>
                  </div>
                </div>

                <div className="space-y-2.5">
                  <div className={`rounded-xl px-3.5 py-2.5 ${sharesMatch ? "bg-indigo-50 text-indigo-950" : "bg-amber-50 text-amber-950"}`}>
                    <div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
                      <span className="text-sm font-semibold">Tổng phần chia</span>
                      <strong className="text-lg font-bold tabular-nums">{sum.toLocaleString("vi-VN")} ₫</strong>
                    </div>
                    {!sharesMatch && <p role="alert" className="mt-1 text-sm text-amber-900">Tổng phần chia phải bằng tổng hóa đơn.</p>}
                  </div>
                  <p className="flex items-start gap-2 text-xs leading-relaxed text-slate-600">
                    <Info className="mt-0.5 size-3.5 shrink-0 text-slate-500" aria-hidden="true" />
                    <span>Số dư sẽ được tính lại sau khi lưu. Hóa đơn đang chờ thanh toán hoặc đã có lịch sử thanh toán sẽ được kiểm tra trước khi cập nhật.</span>
                  </p>
                </div>
              </>
            )}
            {error && (
              <div className="flex items-start gap-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-sm text-rose-800">
                <CircleAlert className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
                <div>
                  <p role="alert">{error}</p>
                  {!draft && (
                    <button type="button" className={`mt-1 cursor-pointer rounded-sm font-semibold underline underline-offset-2 ${buttonFocus}`}
                      onClick={() => { setError(""); setRetry((value) => value + 1); }}>Thử lại</button>
                  )}
                </div>
              </div>
            )}
          </div>

          <footer className="flex shrink-0 justify-end gap-2.5 border-t border-slate-200 bg-white px-4 pt-3 pb-[calc(0.75rem+env(safe-area-inset-bottom))] sm:px-6 sm:py-4">
            <button type="button" disabled={busy} onClick={onClose}
              className={`min-h-11 cursor-pointer rounded-xl border border-slate-300 px-4 text-sm font-semibold text-slate-700 transition-colors hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50 ${buttonFocus}`}>Hủy</button>
            <button type="submit" disabled={busy || !sharesMatch}
              className={`inline-flex min-h-11 flex-1 cursor-pointer items-center justify-center gap-2 rounded-xl bg-indigo-600 px-5 text-sm font-semibold text-white shadow-sm transition-colors enabled:hover:bg-indigo-700 disabled:cursor-not-allowed disabled:opacity-55 sm:flex-none ${buttonFocus}`}>
              {busy && <LoaderCircle className="size-4 animate-spin motion-reduce:animate-none" aria-hidden="true" />}
              {busy ? "Đang lưu..." : "Lưu thay đổi"}
            </button>
          </footer>
        </form>
      </section>
    </div>
  );
}
