import React, { useState } from "react";
import { ChevronDown } from "lucide-react";
import { formatVND } from "../utils/formatters";
import { breakdownLines } from "../utils/breakdownLines";

function ItemsList({ items, nettedNote }) {
  if (!items || !items.length) return null;
  return (
    <ul className="mt-2 px-3 rounded-lg bg-slate-50 border border-slate-200/70 divide-y divide-slate-200/70">
      {items.map((item, i) => (
        <li key={item.transactionId || i} className="flex items-center gap-3 py-2 text-xs">
          <span className="flex-1 min-w-0 text-slate-700">
            {item.transactionTitle}
            {item.isNetted && nettedNote && <span className="text-slate-400"> · {nettedNote}</span>}
          </span>
          <span className="font-semibold text-slate-600 whitespace-nowrap">
            {item.isNetted && nettedNote ? "−" : ""}{formatVND(item.amount)}
          </span>
        </li>
      ))}
    </ul>
  );
}

function BilateralSummary({ summary }) {
  if (!summary) return null;
  return <p className="mx-4 mb-3 rounded-lg bg-indigo-50 px-3 py-2 text-xs font-semibold text-indigo-800">
    Sau cấn trừ hai chiều: {formatVND(summary.gross)} − {formatVND(summary.netted)} = {formatVND(summary.net)}
  </p>;
}

function Line({ line, defaultOpen, from, to }) {
  const [open, setOpen] = useState(defaultOpen);
  const [openDebtorSource, setOpenDebtorSource] = useState(false);
  const value = `${line.sign < 0 ? "−" : ""}${formatVND(line.amount)}`;
  const valueClass = line.sign < 0 ? "text-emerald-600" : "text-slate-900";

  if (line.debtorSource) {
    const ds = line.debtorSource;
    const debtorLabel = from === "Bạn" ? "Bạn" : ds.personName || from;
    const targetLabel = to === "Bạn" ? "bạn" : line.sourceCounterpartName || to;
    const middleLabel = line.sourcePersonName || ds.counterpartName;
    const dsPart = ds.debtTotal > ds.amount;

    return (
      <li className="border-t border-slate-100 px-4 py-3 space-y-2.5">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <span className="block text-sm font-semibold text-slate-800">{line.label}</span>
            <span className="block text-xs text-slate-500 mt-0.5">
              Cấn trừ nợ từ {middleLabel} sang {targetLabel}
            </span>
          </div>
          <span className={`text-sm font-bold whitespace-nowrap ${valueClass}`}>{value}</span>
        </div>

        <div className="space-y-2 pl-3 border-l-2 border-indigo-200">
          {/* Bước 1: A đang nợ B bao nhiêu */}
          <div className="text-xs">
            <div className="flex flex-wrap items-start justify-between gap-2">
              <span className="text-slate-700">
                <span className="font-semibold text-indigo-700">Bước 1:</span>{" "}
                {debtorLabel} đang nợ <strong>{ds.counterpartName}</strong>{" "}
                <strong className="text-slate-900">{formatVND(ds.debtTotal)}</strong>
                {dsPart ? ` (cấn trừ ${formatVND(ds.amount)})` : ""}
              </span>
              {ds.items.length > 0 && (
                <button
                  type="button"
                  onClick={() => setOpenDebtorSource((v) => !v)}
                  aria-expanded={openDebtorSource}
                  aria-label={`${openDebtorSource ? "Thu gọn" : "Xem"} ${ds.items.length} hóa đơn ${ds.personName || from} nợ ${ds.counterpartName}`}
                  className="inline-flex items-center gap-1 text-indigo-600 hover:text-indigo-700 font-semibold shrink-0 cursor-pointer"
                >
                  <span>{openDebtorSource ? "Thu gọn" : `Xem ${ds.items.length} hóa đơn`}</span>
                  <ChevronDown aria-hidden="true" className={`w-3.5 h-3.5 transition-transform ${openDebtorSource ? "rotate-180" : ""}`} />
                </button>
              )}
            </div>
            <BilateralSummary summary={ds.bilateralSummary} />
            {openDebtorSource && <ItemsList items={ds.items} nettedNote={ds.nettedNote} />}
          </div>

          {/* Bước 2: B đang nợ C bao nhiêu -> chuyển sang trả thay */}
          <div className="text-xs">
            <div className="flex flex-wrap items-start justify-between gap-2">
              <span className="text-slate-700">
                <span className="font-semibold text-indigo-700">Bước 2:</span>{" "}
                <strong>{middleLabel}</strong> đang nợ {targetLabel}{" "}
                <strong className="text-slate-900">{formatVND(line.sourceDebtTotal)}</strong>
                {line.partOf ? ` (lấy ${formatVND(line.amount)} trong tổng ${formatVND(line.partOf)})` : ""}
                {` → chuyển ${formatVND(line.amount)} trả thay.`}
              </span>
              {line.items.length > 0 && (
                <button
                  type="button"
                  onClick={() => setOpen((v) => !v)}
                  aria-expanded={open}
                  aria-label={`${open ? "Thu gọn" : "Xem"} ${line.items.length} hóa đơn ${middleLabel} nợ ${line.sourceCounterpartName || to}`}
                  className="inline-flex items-center gap-1 text-indigo-600 hover:text-indigo-700 font-semibold shrink-0 cursor-pointer"
                >
                  <span>{open ? "Thu gọn" : `Xem ${line.items.length} hóa đơn`}</span>
                  <ChevronDown aria-hidden="true" className={`w-3.5 h-3.5 transition-transform ${open ? "rotate-180" : ""}`} />
                </button>
              )}
            </div>
            <BilateralSummary summary={line.sourceSummary} />
            {open && <ItemsList items={line.items} nettedNote={line.nettedNote} />}
          </div>
        </div>
      </li>
    );
  }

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
      <BilateralSummary summary={line.bilateralSummary || line.sourceSummary} />
      {open && (
        <div className="mx-4 mb-3">
          <ItemsList items={line.items} nettedNote={line.nettedNote} />
        </div>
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
  const hasOriginal = lines.some((line) => line.bilateralSummary);
  const detailNote = hasOriginal ? null : breakdown?.nettingDetailNote || note;

  return (
    <section className="bg-white rounded-xl border border-slate-200 overflow-hidden">
      <h3 className="px-4 pt-3.5 pb-2.5 text-sm font-bold text-slate-900">
        Vì sao {from === "Bạn" ? "bạn" : from} chuyển cho {to === "Bạn" ? "bạn" : to} {formatVND(amount)}
      </h3>
      {!hasOriginal && breakdown?.offsetCreditAmount > 0 && <p className="px-4 pb-3 text-xs text-slate-500">Kỳ này chỉ có chi tiết hóa đơn còn lại trong yêu cầu. Chưa đủ snapshot để trình bày đầy đủ nợ trước khi chuyển trả thay.</p>}
      <ul>
        {lines.map((line, i) => <Line key={i} line={line} defaultOpen={i === 0} from={from} to={to} />)}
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
