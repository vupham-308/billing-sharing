// @vitest-environment jsdom
import React from "react";
import { afterEach, expect, test } from "vitest";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import TransferBreakdown from "./TransferBreakdown";

afterEach(cleanup);

test("renders step 1 (debtor -> middleman) and step 2 (middleman -> creditor) with expandable bills", () => {
  const breakdown = {
    debtItems: [{ transactionId: "t1", transactionTitle: "Ăn tối", amount: 1396001 }],
    nettedItems: [{ transactionId: "t2", transactionTitle: "Ăn sáng", amount: 50000 }],
    transferredDebtAmount: 537062,
    transferSources: [
      {
        personName: "Kai",
        counterpartName: "Vĩ Tuấn Lý",
        amount: 537062,
        debtTotal: 775439,
        items: [{ transactionId: "bc1", transactionTitle: "Hóa đơn Kai - Lý", amount: 775439 }],
        debtorSource: {
          personName: "Trần Mai Công Hưng",
          counterpartName: "Kai",
          amount: 537062,
          debtTotal: 537062,
          items: [{ transactionId: "ab1", transactionTitle: "Hóa đơn Hưng - Kai", amount: 537062 }],
        },
      },
    ],
  };

  render(
    <TransferBreakdown
      breakdown={breakdown}
      from="Trần Mai Công Hưng"
      to="Vĩ Tuấn Lý"
      amount={1883063}
    />
  );

  expect(screen.getByText(/Bước 1:/)).toBeTruthy();
  expect(screen.getByText(/Bước 2:/)).toBeTruthy();
  expect(screen.getByText(/lấy 537\.062\s*₫ trong tổng 775\.439\s*₫/)).toBeTruthy();

  // Expand Step 1 bills (Hưng -> Kai) (index 0 is nettedItems)
  const step1Btn = screen.getByRole("button", { name: "Xem 1 hóa đơn Trần Mai Công Hưng nợ Kai" });
  fireEvent.click(step1Btn);
  expect(screen.getByText("Hóa đơn Hưng - Kai")).toBeTruthy();

  // Expand Step 2 bills (Kai -> Lý)
  const step2Btn = screen.getByRole("button", { name: "Xem 1 hóa đơn Kai nợ Vĩ Tuấn Lý" });
  fireEvent.click(step2Btn);
  expect(screen.getByText("Hóa đơn Kai - Lý")).toBeTruthy();
});

test("legacy snapshots without debtorSource still show their original source bills", () => {
  render(<TransferBreakdown from="Hưng" to="Lý" amount={537062} breakdown={{
    transferredDebtAmount: 537062, transferSources: [{ personName: "Kai", counterpartName: "Lý", amount: 537062,
      debtTotal: 775439, items: [{ transactionTitle: "Hóa đơn kỳ cũ", amount: 775439 }] }],
  }} />);
  expect(screen.queryByText(/Bước 1:/)).toBeNull();
  expect(screen.getByText("Hóa đơn kỳ cũ")).toBeTruthy();
  expect(screen.getByText(/Trả thay khoản Kai nợ Lý/)).toBeTruthy();
});

test("two steps expand independently and show reverse bills as deductions", () => {
  render(<TransferBreakdown from="Bạn" to="Lý" amount={537062} breakdown={{ transferSources: [{
    personName: "Kai", counterpartName: "Lý", amount: 537062, debtTotal: 775439,
    items: [{ transactionTitle: "Kai-Lý", amount: 775439 }], debtorSource: {
      personName: "Hưng", counterpartName: "Kai", amount: 537062, debtTotal: 800000,
      items: [{ transactionTitle: "Hưng-Kai", amount: 900000 }, { transactionTitle: "Chiều ngược", amount: 100000, isNetted: true }],
    },
  }] }} />);
  expect(screen.getByText(/Bạn đang nợ/)).toBeTruthy();
  const first = screen.getByRole("button", { name: "Xem 2 hóa đơn Hưng nợ Kai" });
  expect(first.getAttribute("aria-expanded")).toBe("false");
  expect(screen.getByText("Kai-Lý")).toBeTruthy();
  fireEvent.click(first);
  expect(screen.getByText("Hưng-Kai")).toBeTruthy();
  const reverse = screen.getByText(/Chiều ngược/).closest("li");
  expect(reverse.textContent).toMatch(/−100\.000/);
  expect(reverse.textContent).toContain("trừ phần của Kai");
  fireEvent.click(screen.getByRole("button", { name: "Thu gọn 1 hóa đơn Kai nợ Lý" }));
  expect(screen.queryByText("Kai-Lý")).toBeNull();
  expect(screen.getByText("Hưng-Kai")).toBeTruthy();
});

test("shows original bills, the bilateral equation and full replacement payment", () => {
  render(<TransferBreakdown from="Bạn" to="C" amount={250000} breakdown={{
    originalDebtSource: { debtTotal: 800000, items: [{ transactionTitle: "Gốc", amount: 1500000 }, { transactionTitle: "Chiều ngược", amount: 700000, isNetted: true }] },
    fullOffsetSources: [{ personName: "A", counterpartName: "B", amount: 550000, debtTotal: 550000, items: [] }],
    fullTransferOutSources: [], offsetCreditAmount: 300000, nettingDetailNote: "Cấn trừ -300.000đ",
  }} />);
  expect(screen.getByText(/Sau cấn trừ hai chiều:/).textContent).toMatch(/1\.500\.000.*700\.000.*800\.000/);
  expect(screen.getByText(/A nợ bạn, chuyển thẳng cho C/)).toBeTruthy();
  expect(screen.getByText(/−550\.000/)).toBeTruthy();
  expect(screen.queryByText("Cấn trừ -300.000đ")).toBeNull();
});
