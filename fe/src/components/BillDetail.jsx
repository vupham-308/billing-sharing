import React, { useEffect, useRef } from "react";
import { X } from "lucide-react";
import { formatMoney, formatDate, initialOf } from "../utils/formatters";

/** Nội dung chi tiết một hóa đơn: người trả, tổng tiền, phần của từng người. */
export function BillDetailBody({ tx, groupName }) {
  if (!tx) return null;
  const members = tx.sharingMembers || [];
  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-col gap-1">
        <span className="text-sm text-muted">{groupName ? `${groupName} · ` : ""}{formatDate(tx.createdAt)}</span>
        <span className="num text-[30px] font-extrabold tracking-tight">{formatMoney(tx.totalAmount)}</span>
        <span className="text-sm text-[#555A66]"><b className="text-ink">{tx.payerName}</b> đã trả</span>
      </div>
      <div>
        <h3 className="m-0 mb-2 text-sm font-semibold text-[#555A66]">Chia cho {members.length} người</h3>
        <ul className="list-none m-0 p-0 rounded-2xl border border-line overflow-hidden">
          {members.map((m, i) => (
            <li key={m.id || m.userId || i} className={`flex items-center gap-3 px-3.5 py-3 ${i ? "border-t border-line" : ""}`}>
              <span className="w-8 h-8 rounded-full bg-[#F0F1F4] text-ink text-sm font-bold flex items-center justify-center shrink-0">{initialOf(m.userName)}</span>
              <span className="flex-1 min-w-0 truncate text-[15px]">{m.userName}</span>
              {m.userId === tx.payerId ? (
                <span className="text-xs font-semibold text-muted">người trả</span>
              ) : m.isPaid ? (
                <span className="text-xs font-semibold px-2 py-0.5 rounded-full bg-[#EDE7FE] text-[#5B21B6]">đã xong</span>
              ) : null}
              <span className="num text-[15px] font-bold">{formatMoney(m.amount)}</span>
            </li>
          ))}
        </ul>
      </div>
    </div>
  );
}

/** Bảng chi tiết hóa đơn dạng bottom sheet (mobile) / hộp thoại (desktop). */
export default function BillSheet({ tx, groupName, onClose }) {
  const closeRef = useRef(null);
  useEffect(() => {
    if (!tx) return undefined;
    closeRef.current?.focus();
    const onKey = (e) => e.key === "Escape" && onClose();
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [tx, onClose]);
  if (!tx) return null;
  return (
    <div className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/45" onClick={onClose}>
      <section
        role="dialog"
        aria-modal="true"
        aria-labelledby="bill-sheet-title"
        onClick={(e) => e.stopPropagation()}
        className="w-full sm:max-w-md max-h-[88dvh] overflow-y-auto bg-white rounded-t-[24px] sm:rounded-[24px] px-5 pt-3 pb-[calc(20px+env(safe-area-inset-bottom))] sm:p-6"
      >
        <div aria-hidden="true" className="sm:hidden mx-auto mb-3 w-10 h-1 rounded-full bg-[#D7DAE0]" />
        <div className="flex items-start justify-between gap-3 mb-3">
          <h2 id="bill-sheet-title" className="m-0 text-xl font-bold">{tx.title}</h2>
          <button ref={closeRef} type="button" onClick={onClose} aria-label="Đóng" className="w-10 h-10 -mr-2 -mt-1 rounded-full flex items-center justify-center hover:bg-[#F0F1F4] cursor-pointer">
            <X className="w-5 h-5" />
          </button>
        </div>
        <BillDetailBody tx={tx} groupName={groupName} />
      </section>
    </div>
  );
}
