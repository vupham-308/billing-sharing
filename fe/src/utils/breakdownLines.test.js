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
