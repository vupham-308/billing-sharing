/**
 * Chuyển breakdown của backend thành các dòng "Vì sao là …", mỗi dòng kèm danh sách hóa đơn nếu có.
 * Tổng các dòng luôn bằng số tiền của khoản chuyển: phần chênh (nếu có) thành một dòng riêng.
 */
export function breakdownLines(b, from, to, amount) {
  if (!b) return [];
  const low = (name) => (name === "Bạn" ? "bạn" : name);
  const sum = (items) => items.reduce((s, x) => s + (x.amount || 0), 0);
  const sourceSummary = (source) => {
    const items = source?.items || [];
    if (!items.length || source.debtTotal == null) return null;
    const gross = sum(items.filter((i) => !i.isNetted));
    const netted = sum(items.filter((i) => i.isNetted));
    return gross - netted === source.debtTotal ? { gross, netted, net: source.debtTotal } : null;
  };
  const original = b.originalDebtSource;
  const originalItems = original?.items || [];
  const originalGross = sum(originalItems.filter((i) => !i.isNetted));
  const originalNetted = sum(originalItems.filter((i) => i.isNetted));
  const fullOffsets = b.fullOffsetSources || [];
  const fullOut = b.fullTransferOutSources || [];
  const expected = originalGross - originalNetted + (b.transferredDebtAmount || 0)
    - sum(fullOffsets) - sum(fullOut) - (b.cycleOffsetAmount || 0);
  const useOriginal = originalItems.length > 0 && originalGross - originalNetted === original.debtTotal
    && Array.isArray(b.fullOffsetSources) && Array.isArray(b.fullTransferOutSources)
    && expected === (amount ?? b.netAmount);
  const debtItems = useOriginal ? originalItems.filter((i) => !i.isNetted) : b.debtItems || [];
  const nettedItems = useOriginal ? originalItems.filter((i) => i.isNetted) : b.nettedItems || [];
  const lines = [];
  const gross = debtItems.length ? sum(debtItems) : b.grossDebt || 0;
  if (gross) {
    lines.push({ label: `Phần của ${low(from)} trong ${debtItems.length ? `${debtItems.length} ` : ""}hóa đơn ${low(to)} trả`, amount: gross, sign: 1, items: debtItems });
  }
  const netted = nettedItems.length ? sum(nettedItems) : b.nettedCredit || 0;
  if (netted) {
    lines.push({ label: `Trừ phần của ${low(to)} trong ${nettedItems.length ? `${nettedItems.length} ` : ""}hóa đơn ${low(from)} trả`, amount: netted, sign: -1, items: nettedItems });
  }
  if (useOriginal && lines.length) lines.at(-1).bilateralSummary = { gross, netted, net: gross - netted };
  const third = b.transferredDebtorName || "thành viên khác";
  const sourceLine = (src, label, sign) => ({
    label,
    amount: src.amount ?? 0,
    sourcePersonName: src.personName,
    sourceCounterpartName: src.counterpartName,
    sourceDebtTotal: src.debtTotal ?? src.amount ?? 0,
    sourceSummary: sourceSummary(src),
    sign,
    items: src.items || [],
    // Chỉ lấy một phần khoản nợ đó: nói rõ để tổng hóa đơn lớn hơn số tiền không gây khó hiểu.
    partOf: src.debtTotal != null && src.amount < src.debtTotal ? src.debtTotal : null,
    // Hóa đơn chiều ngược (counterpart nợ person) làm giảm khoản nợ đó.
    nettedNote: `trừ phần của ${src.counterpartName}, hóa đơn ${src.personName} trả`,
    debtorSource: src.debtorSource
      ? {
          bilateralSummary: sourceSummary(src.debtorSource),
          personName: src.debtorSource.personName,
          counterpartName: src.debtorSource.counterpartName,
          amount: src.debtorSource.amount ?? src.amount ?? 0,
          debtTotal: src.debtorSource.debtTotal ?? src.debtorSource.amount ?? src.amount ?? 0,
          items: src.debtorSource.items || [],
          nettedNote: `trừ phần của ${src.debtorSource.counterpartName}, hóa đơn ${src.debtorSource.personName} trả`,
        }
      : null,
  });
  if (b.transferSources?.length) {
    b.transferSources.forEach((src) => lines.push(sourceLine(src, `Trả thay khoản ${src.personName} nợ ${low(to)}`, 1)));
  } else if (b.transferredDebtAmount > 0) {
    lines.push({ label: `Trả thay khoản ${third} nợ ${low(to)}`, amount: b.transferredDebtAmount, sign: 1, items: [] });
  }
  const offsets = useOriginal ? fullOffsets : b.offsetSources;
  if (offsets?.length) {
    offsets.forEach((src) => lines.push(sourceLine(src, `${src.personName} nợ ${low(from)}, chuyển thẳng cho ${low(to)}`, -1)));
  } else if (!useOriginal && b.offsetCreditAmount > 0) {
    lines.push({ label: `${third} nợ ${low(from)}, chuyển thẳng cho ${low(to)}`, amount: b.offsetCreditAmount, sign: -1, items: [] });
  }
  if (useOriginal) fullOut.forEach((src) => lines.push(sourceLine(src, `Chuyển phần ${low(from)} nợ ${low(to)} sang trả ${src.counterpartName}`, -1)));
  if (b.cycleOffsetAmount > 0) {
    lines.push({ label: "Bù trừ nợ vòng giữa các thành viên", amount: b.cycleOffsetAmount, sign: -1, items: [] });
  }
  const total = lines.reduce((s, l) => s + l.sign * l.amount, 0);
  const target = amount ?? b.netAmount;
  if (lines.length && target != null && total !== target) {
    const diff = target - total;
    lines.push({ label: "Điều chỉnh khi cấn trừ với thành viên khác", amount: Math.abs(diff), sign: diff < 0 ? -1 : 1, items: [] });
  }
  return lines;
}
