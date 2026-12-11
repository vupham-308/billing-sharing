import React, { useState } from "react";
import { ChevronDown } from "lucide-react";
import { formatVND } from "../utils/formatters";
import { breakdownLines } from "../utils/breakdownLines";

function Line({ line, defaultOpen }) {
  const [open, setOpen] = useState(defaultOpen);
  const value = `${line.sign < 0 ? "−" : ""}${formatVND(line.amount)}`;
  const valueClass = line.sign < 0 ? "text-emerald-600" : "text-slate-900";

  if (!line.items.length) {
    return (
      <li className="flex items-center gap-3 px-4 py-3 border-t border-slate-100">
        <span className="flex-1 min-w-0 text-sm text-slate-800">{line.label}</span>
        <span className={`text-sm font-bold whitespace-nowrap ${valueClass}`}>{value}</span>
      </li>
    );
  }

  return (
    <li className="border-t border-slate-100">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        aria-expanded={open}
        className="w-full flex items-center gap-3 px-4 py-3 text-left hover:bg-slate-50 transition-colors cursor-pointer"
      >
        <span className="flex-1 min-w-0">
          <span className="block text-sm font-semibold text-slate-800">{line.label}</span>
          <span className="block text-xs text-slate-500">
            {open ? "Thu gọn" : `Xem ${line.items.length} hóa đơn`}
            {line.partOf ? ` · lấy ${formatVND(line.amount)} trong tổng ${formatVND(line.partOf)}` : ""}
          </span>
        </span>
        <span className={`text-sm font-bold whitespace-nowrap ${valueClass}`}>{value}</span>
        <ChevronDown aria-hidden="true" className={`w-4 h-4 text-slate-400 shrink-0 transition-transform ${open ? "rotate-180" : ""}`} />
      </button>
      {open && (
        <ul className="mx-4 mb-3 px-3 rounded-lg bg-slate-50 border border-slate-200/70 divide-y divide-slate-200/70">
          {line.items.map((item, i) => (
            <li key={item.transactionId || i} className="flex items-center gap-3 py-2 text-xs">
              <span className="flex-1 min-w-0 text-slate-700">
                {item.transactionTitle}
                {item.isNetted && line.nettedNote && <span className="text-slate-400"> · {line.nettedNote}</span>}
              </span>
              <span className="font-semibold text-slate-600 whitespace-nowrap">
                {item.isNetted && line.nettedNote ? "−" : ""}{formatVND(item.amount)}
              </span>
            </li>
          ))}
        </ul>
      )}
    </li>
  );
}

/**
 * "Vì sao A chuyển cho B X đ": từng khoản cộng/trừ, mỗi khoản mở ra được danh sách hóa đơn.
 * `from`/`to` là tên hiển thị, dùng "Bạn" cho người đang xem.
 */
export default function TransferBreakdown({ breakdown, from, to, amount, viewerIsReceiver = false, note }) {
  const lines = breakdownLines(breakdown, from, to, amount);
  if (!lines.length) return null;
  const detailNote = breakdown?.nettingDetailNote || note;

  return (
    <section className="bg-white rounded-xl border border-slate-200 overflow-hidden">
      <h3 className="px-4 pt-3.5 pb-2.5 text-sm font-bold text-slate-900">
        Vì sao {from === "Bạn" ? "bạn" : from} chuyển cho {to === "Bạn" ? "bạn" : to} {formatVND(amount)}
      </h3>
      <ul>
        {lines.map((line, i) => <Line key={i} line={line} defaultOpen={i === 0} />)}
      </ul>
      <div className="flex items-center justify-between gap-3 px-4 py-3 bg-slate-50 border-t border-slate-200">
        <span className="text-sm font-bold text-slate-900">{viewerIsReceiver ? "Bạn được nhận" : `${from} cần chuyển`}</span>
        <span className={`text-base font-extrabold whitespace-nowrap ${viewerIsReceiver ? "text-emerald-600" : "text-rose-600"}`}>
          {formatVND(amount)}
        </span>
      </div>
      {detailNote && <p className="m-0 px-4 py-3 border-t border-slate-100 text-xs text-slate-600 leading-relaxed">{detailNote}</p>}
    </section>
  );
}
