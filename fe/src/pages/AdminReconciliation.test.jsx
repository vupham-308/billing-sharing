// @vitest-environment jsdom
import React from "react";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import AdminReconciliation from "./AdminReconciliation";
import AdminPaymentRequests from "./AdminPaymentRequests";

const recon = vi.hoisted(() => ({ report: vi.fn(), recalculate: vi.fn(), markPaid: vi.fn(), deleteInterim: vi.fn() }));
const prs = vi.hoisted(() => ({ list: vi.fn(), detail: vi.fn(), complete: vi.fn(), cancel: vi.fn() }));
vi.mock("../services/api", () => ({
  adminReconciliationApi: recon, adminPaymentRequestApi: prs,
  adminTransactionApi: { groups: vi.fn().mockResolvedValue([]) },
}));
vi.mock("../components/Navbar", () => ({ default: () => null }));

const report = {
  generatedAt: "2026-12-11T10:00:00",
  shareIssues: [{ type: "IN_COMPLETED_REQUEST", shareId: "s1", transactionId: "t1", title: "Điện tháng 11", groupName: "Nhà",
    debtorName: "Minh", payerName: "Kai", amount: 120000, isPaid: false, createdAt: "2026-11-01T00:00:00", paymentRequestIds: ["p1"] }],
  interimIssues: [], requestIssues: [],
  balanceIssues: [{ userId: "u1", userName: "Minh", email: "m@x", groupId: null, groupName: null, stored: 0, derived: -120000 }],
};

beforeEach(() => { vi.clearAllMocks(); recon.report.mockResolvedValue(report); });
afterEach(cleanup);

test("marking orphaned bills paid requires a reason and reloads the report", async () => {
  recon.markPaid.mockResolvedValue({ updated: 1 });
  render(<MemoryRouter><AdminReconciliation /></MemoryRouter>);
  expect(await screen.findByText("Điện tháng 11")).toBeTruthy();
  expect(screen.getByText("-120.000 đ")).toBeTruthy();
  fireEvent.click(screen.getByLabelText("Chọn Điện tháng 11 của Minh"));
  fireEvent.click(screen.getByRole("button", { name: "Đánh dấu đã trả (1)" }));
  fireEvent.click(screen.getByRole("button", { name: "Đánh dấu đã trả" }));
  expect(await screen.findByText("Vui lòng nhập lý do (ít nhất 3 ký tự).")).toBeTruthy();
  expect(recon.markPaid).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText("Lý do (ghi vào nhật ký)"), { target: { value: "Đã trả qua cấn trừ kỳ 3" } });
  fireEvent.click(screen.getByRole("button", { name: "Đánh dấu đã trả" }));
  await waitFor(() => expect(recon.markPaid).toHaveBeenCalledWith(["s1"], "Đã trả qua cấn trừ kỳ 3"));
  expect(await screen.findByText("Đã đánh dấu 1 bill là đã trả.")).toBeTruthy();
  expect(recon.report).toHaveBeenCalledTimes(2);
});

test("recalculating balances warns while bill problems remain", async () => {
  render(<MemoryRouter><AdminReconciliation /></MemoryRouter>);
  fireEvent.click(await screen.findByRole("button", { name: "Tính lại số dư (1 người)" }));
  expect(screen.getByText(/Còn 1 vấn đề về bill/)).toBeTruthy();
});

test("payment request detail blocks cancelling a cluster with a completed request", async () => {
  prs.detail.mockResolvedValue({
    request: { id: "p1", debtorName: "Thành", creditorName: "Kai", amount: 60000, status: "PENDING", createdAt: "2026-12-01T09:00:00" },
    breakdown: { formula: "Nợ gốc 0 + 60.000 (Nhận nợ thay Minh)", nettingDetailNote: "Hóa đơn 60.000đ đã chuyển sang Thành trả thay", interimPlans: [] },
    shares: [], interimPlans: [], waitingInterims: [],
    cancelGroup: [{ id: "p1", debtorName: "Thành", creditorName: "Kai", amount: 60000, status: "PENDING" },
      { id: "p2", debtorName: "Thành", creditorName: "Minh", amount: 40000, status: "COMPLETED" }],
    cancelBlockers: ["Yêu cầu Thành → Minh (40000đ) trong cùng cụm cấn trừ đã hoàn tất"],
  });
  render(<MemoryRouter initialEntries={["/admin/payment-requests/p1"]}><Routes>
    <Route path="/admin/payment-requests/:id" element={<AdminPaymentRequests />} /></Routes></MemoryRouter>);
  expect(await screen.findByText("Hóa đơn 60.000đ đã chuyển sang Thành trả thay")).toBeTruthy();
  expect(screen.getByRole("button", { name: "Hủy cả cụm (2 yêu cầu)" }).disabled).toBe(true);
  expect(screen.getByText(/Không thể hủy: Yêu cầu Thành → Minh/)).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Xác nhận đã nhận tiền" }));
  fireEvent.change(screen.getByLabelText("Lý do (ghi vào nhật ký)"), { target: { value: "Thành trả tiền mặt" } });
  prs.complete.mockResolvedValue({});
  fireEvent.click(screen.getByRole("button", { name: "Xác nhận" }));
  await waitFor(() => expect(prs.complete).toHaveBeenCalledWith("p1", "Thành trả tiền mặt"));
});
