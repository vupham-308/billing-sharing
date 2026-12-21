import { expect, test } from "vitest";
import { breakdownLines } from "./breakdownLines";

test("lists bills per line and the lines add up to the transfer amount", () => {
  const lines = breakdownLines({
    grossDebt: 420000,
    nettedCredit: 150000,
    offsetCreditAmount: 90000,
    transferredDebtorName: "Minh",
    debtItems: [{ transactionTitle: "Tiền điện", amount: 300000 }, { transactionTitle: "Đi chợ", amount: 120000 }],
    nettedItems: [{ transactionTitle: "Internet", amount: 150000 }],
  }, "Bạn", "Kai", 180000);
  expect(lines.map((l) => l.label)).toEqual([
    "Phần của bạn trong 2 hóa đơn Kai trả",
    "Trừ phần của Kai trong 1 hóa đơn bạn trả",
    "Minh nợ bạn, chuyển thẳng cho Kai",
  ]);
  expect(lines[0].items).toHaveLength(2);
  expect(lines.reduce((s, l) => s + l.sign * l.amount, 0)).toBe(180000);
});

test("adds an adjustment line instead of showing numbers that do not add up", () => {
  const lines = breakdownLines({ grossDebt: 100000, debtItems: [] }, "Linh", "Bạn", 80000);
  expect(lines.at(-1)).toMatchObject({ amount: 20000, sign: -1 });
  expect(lines.reduce((s, l) => s + l.sign * l.amount, 0)).toBe(80000);
});

test("no breakdown gives no lines", () => {
  expect(breakdownLines(null, "Bạn", "Kai", 1)).toEqual([]);
});

test("pass-through lines carry their own bills and say when only part of a debt is used", () => {
  const lines = breakdownLines({
    debtItems: [{ transactionTitle: "Tiền nhà", amount: 2500000 }],
    offsetCreditAmount: 693759,
    offsetSources: [{
      personName: "Duy Thành Nguyễn", counterpartName: "Minh", amount: 693759, debtTotal: 900000,
      items: [
        { transactionTitle: "Ăn tối", amount: 1000000, isNetted: false },
        { transactionTitle: "Cà phê", amount: 100000, isNetted: true },
      ],
    }],
  }, "Minh", "Bạn", 2500000 - 693759);
  const offset = lines[1];
  expect(offset.label).toBe("Duy Thành Nguyễn nợ Minh, chuyển thẳng cho bạn");
  expect(offset.items).toHaveLength(2);
  expect(offset.partOf).toBe(900000);
  expect(offset.nettedNote).toBe("trừ phần của Minh, hóa đơn Duy Thành Nguyễn trả");
  expect(lines).toHaveLength(2);
});

test("transferSources carry debtorSource so UI can show A->B debt before offsetting into B->C", () => {
  const lines = breakdownLines({
    debtItems: [{ transactionTitle: "Tiền nhà", amount: 1396001 }],
    nettedItems: [{ transactionTitle: "Ăn sáng", amount: 50000 }],
    transferredDebtAmount: 537062,
    transferSources: [{
      personName: "Kai",
      counterpartName: "Vĩ Tuấn Lý",
      amount: 537062,
      debtTotal: 775439,
      items: [{ transactionTitle: "Cà phê", amount: 775439 }],
      debtorSource: {
        personName: "Trần Mai Công Hưng",
        counterpartName: "Kai",
        amount: 537062,
        debtTotal: 537062,
        items: [{ transactionTitle: "Ăn tối", amount: 537062 }],
      },
    }],
  }, "Trần Mai Công Hưng", "Vĩ Tuấn Lý", 1883063);

  const transferLine = lines[2];
  expect(transferLine.amount).toBe(537062);
  expect(transferLine.debtorSource).toMatchObject({
    personName: "Trần Mai Công Hưng",
    counterpartName: "Kai",
    amount: 537062,
    debtTotal: 537062,
  });
  expect(transferLine.debtorSource.items).toHaveLength(1);
  expect(lines.reduce((total, line) => total + line.sign * line.amount, 0)).toBe(1883063);
  expect(lines.some((line) => line.label.startsWith("Điều chỉnh"))).toBe(false);
});

test("legacy aggregate transfer amounts work without source snapshots", () => {
  const lines = breakdownLines({ transferredDebtAmount: 537062, transferredDebtorName: "Kai" }, "Hưng", "Lý", 537062);
  expect(lines).toEqual([{ label: "Trả thay khoản Kai nợ Lý", amount: 537062, sign: 1, items: [] }]);
});

test("explicit zero totals are not replaced with the transfer amount", () => {
  const [line] = breakdownLines({ transferSources: [{ amount: 100, debtTotal: 0,
    debtorSource: { debtTotal: 0, amount: 0 } }] }, "A", "C", 100);
  expect(line.sourceDebtTotal).toBe(0);
  expect(line.debtorSource.debtTotal).toBe(0);
  expect(line.debtorSource.amount).toBe(0);
});

test("original snapshot explains full two-way debt before the full third-party payment", () => {
  const b = { netAmount: 250000, grossDebt: 1250000, nettedCredit: 700000,
    debtItems: [{ transactionTitle: "Còn lại", amount: 1250000 }], nettedItems: [{ amount: 700000 }],
    offsetCreditAmount: 300000, offsetSources: [{ personName: "A", amount: 300000 }],
    originalDebtSource: { debtTotal: 800000, items: [{ transactionTitle: "Còn lại", amount: 1250000 },
      { transactionTitle: "Đã chuyển sang Hưng", amount: 250000 }, { amount: 700000, isNetted: true }] },
    fullOffsetSources: [{ personName: "A", counterpartName: "B", amount: 550000, debtTotal: 550000 }], fullTransferOutSources: [],
  };
  const lines = breakdownLines(b, "B", "C", 250000);
  expect(lines.map((line) => line.sign * line.amount)).toEqual([1500000, -700000, -550000]);
  expect(lines[1].bilateralSummary).toEqual({ gross: 1500000, netted: 700000, net: 800000 });
  expect(lines.reduce((sum, line) => sum + line.sign * line.amount, 0)).toBe(250000);
  expect(lines.some((line) => line.label.startsWith("Điều chỉnh"))).toBe(false);
});
