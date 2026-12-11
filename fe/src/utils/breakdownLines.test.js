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
