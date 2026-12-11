// @vitest-environment jsdom
import React from "react";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AppDataProvider } from "../context/AppDataContext";
import Groups from "./Groups";

const mocks = vi.hoisted(() => ({
  groups: vi.fn(), transactions: vi.fn(), members: vi.fn(), addMember: vi.fn(),
  debts: vi.fn(), credits: vi.fn(), info: vi.fn(),
}));
vi.mock("../context/AuthContext", () => ({
  useAuth: () => ({ user: { id: "u1", fullName: "An", role: "USER" }, isLoading: false, refreshUser: vi.fn() }),
}));
vi.mock("../services/api", () => ({
  groupApi: { getGroups: mocks.groups, getGroupTransactions: mocks.transactions, getMembers: mocks.members, addMember: mocks.addMember },
  paymentRequestApi: { getMyDebts: mocks.debts, getMyCredits: mocks.credits },
  paymentInfoApi: { getMyInfo: mocks.info },
  transactionApi: {},
}));
vi.mock("../components/modals/PaymentInfoModal", () => ({ default: () => null }));
vi.mock("../components/modals/VietQrModal", () => ({ default: () => null }));
vi.mock("../components/modals/CreateTransactionModal", () => ({ default: () => null }));
vi.mock("../components/modals/CreateGroupModal", () => ({ default: () => null }));

beforeEach(() => {
  vi.clearAllMocks();
  mocks.groups.mockResolvedValue([
    { id: "g1", name: "Nhóm Một", createdById: "u1", memberCount: 1, myBalanceInGroup: 50000 },
    { id: "g2", name: "Nhóm Hai", createdById: "u2", memberCount: 3, myBalanceInGroup: -20000 },
  ]);
  mocks.transactions.mockImplementation(async (id) => ({
    content: [{ id: `t-${id}`, title: `Hóa đơn ${id}`, totalAmount: 90000, payer: { id: "u1" }, groupId: id, createdAt: "2026-09-22T10:00:00" }],
    totalPages: 1,
  }));
  mocks.debts.mockResolvedValue([]);
  mocks.credits.mockResolvedValue([]);
  mocks.info.mockResolvedValue(null);
  mocks.members.mockResolvedValue([{ userId: "u1", fullName: "An", email: "an@example.com" }]);
});
afterEach(cleanup);

const app = (path = "/groups") => (
  <MemoryRouter initialEntries={[path]}>
    <AppDataProvider>
      <Routes>
        <Route path="/groups" element={<Groups />} />
        <Route path="/groups/:groupId" element={<Groups />} />
      </Routes>
    </AppDataProvider>
  </MemoryRouter>
);
const bills = () => screen.getByTestId("group-bills").textContent;

test("opens the first group and switches groups without reloading shared data", async () => {
  render(app());
  await waitFor(() => expect(bills()).toContain("Hóa đơn g1"));
  expect(screen.getByRole("button", { name: /Nhóm Một/, pressed: true })).toBeTruthy();
  expect(screen.getByText("+50.000 đ", { selector: "span" })).toBeTruthy();

  fireEvent.click(screen.getByRole("button", { name: /Nhóm Hai/ }));
  await waitFor(() => expect(bills()).toContain("Hóa đơn g2"));
  expect(bills()).not.toContain("Hóa đơn g1");
  expect(mocks.groups).toHaveBeenCalledTimes(1);
  expect(mocks.debts).toHaveBeenCalledTimes(1);
  expect(mocks.members).not.toHaveBeenCalled();
});

test("only the creator sees add-member and early settlement; adding by email updates the count", async () => {
  mocks.addMember.mockResolvedValue({ userId: "u3", fullName: "Bình", email: "binh@example.com" });
  render(app("/groups/g1"));
  fireEvent.click(await screen.findByRole("button", { name: "Thêm thành viên" }));
  await screen.findByText("an@example.com");
  fireEvent.change(screen.getByLabelText("Email thành viên mới"), { target: { value: "BINH@example.com" } });
  fireEvent.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Thêm thành viên", exact: true }));
  await screen.findByText("Đã thêm Bình vào nhóm.");
  expect(mocks.addMember).toHaveBeenCalledWith("g1", { email: "binh@example.com" });
  expect(screen.getByRole("tab", { name: "Thành viên (2)" })).toBeTruthy();
  expect(screen.getByRole("button", { name: "Chốt sổ sớm" })).toBeTruthy();

  cleanup();
  render(app("/groups/g2"));
  await waitFor(() => expect(bills()).toContain("Hóa đơn g2"));
  expect(screen.queryByRole("button", { name: "Thêm thành viên" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Chốt sổ sớm" })).toBeNull();
});

test("loads every backend page of a group", async () => {
  mocks.transactions.mockImplementation(async (id, { page }) => ({
    content: [{ id: `${id}-${page}`, title: `${id} trang ${page}`, totalAmount: 1000, createdAt: "2026-09-22" }],
    totalPages: 2,
  }));
  render(app("/groups/g1"));
  await waitFor(() => expect(bills()).toContain("g1 trang 1"));
  expect(bills()).toContain("g1 trang 0");
});

test("a late response from the previous group cannot overwrite the current one", async () => {
  render(app("/groups/g2"));
  await waitFor(() => expect(bills()).toContain("Hóa đơn g2"));
  let resolveOld;
  mocks.transactions.mockImplementation((id) => (id === "g1"
    ? new Promise((resolve) => { resolveOld = resolve; })
    : Promise.resolve({ content: [{ id: "new", title: "Nhóm đang chọn", totalAmount: 1, groupId: "g2" }], totalPages: 1 })));
  fireEvent.click(screen.getByRole("button", { name: /Nhóm Một/ }));
  fireEvent.click(screen.getByRole("button", { name: /Nhóm Hai/ }));
  await waitFor(() => expect(bills()).toContain("Nhóm đang chọn"));
  resolveOld({ content: [{ id: "old", title: "Kết quả cũ", groupId: "g1" }], totalPages: 1 });
  await new Promise((r) => setTimeout(r, 0));
  expect(bills()).not.toContain("Kết quả cũ");
});

test("tapping a bill on mobile opens its detail sheet with each person's share", async () => {
  mocks.transactions.mockResolvedValue({
    content: [{
      id: "t1", title: "Tiền điện", totalAmount: 300000, payer: { id: "u2", fullName: "Kai" }, createdAt: "2026-09-22",
      sharingMembers: [
        { userId: "u1", fullName: "An", shareAmount: 150000 },
        { userId: "u2", fullName: "Kai", shareAmount: 150000 },
      ],
    }],
    totalPages: 1,
  });
  render(app("/groups/g1"));
  fireEvent.click(await screen.findByRole("button", { name: /Tiền điện/ }));
  const sheet = await screen.findByRole("dialog");
  expect(within(sheet).getByText("Kai", { selector: "b" })).toBeTruthy();
  expect(within(sheet).getByText("người trả")).toBeTruthy();
  expect(within(sheet).getByText("Bạn")).toBeTruthy();
  expect(within(sheet).getAllByText("150.000 đ")).toHaveLength(2);
  fireEvent.click(within(sheet).getByRole("button", { name: "Đóng" }));
  expect(screen.queryByRole("dialog")).toBeNull();
});
