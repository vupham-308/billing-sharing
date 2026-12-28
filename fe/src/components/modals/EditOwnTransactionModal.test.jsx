// @vitest-environment jsdom
import React from "react";
import { afterEach, test, expect, vi } from "vitest";
import { render, screen, fireEvent, waitFor, cleanup } from "@testing-library/react";
import EditOwnTransactionModal from "./EditOwnTransactionModal";
import { transactionApi, groupApi } from "../../services/api";
vi.mock("../../services/api", () => ({ transactionApi: { getTransaction: vi.fn(), update: vi.fn() }, groupApi: { getMembers: vi.fn() } }));
afterEach(() => { cleanup(); vi.clearAllMocks(); });
test("owner edits invoice with every group member and saves the allocation", async () => {
  transactionApi.getTransaction.mockResolvedValue({ id: "t1", groupId: "g1", title: "Ăn tối", totalAmount: 100,
    payer: { id: "owner" }, sharingMembers: [{ id: "s1", userId: "owner", fullName: "Bạn", shareAmount: 100, isPaid: true }] });
  groupApi.getMembers.mockResolvedValue([{ userId: "owner", fullName: "Bạn" }, { userId: "lan", fullName: "Lan" }]);
  transactionApi.update.mockResolvedValue(undefined);
  const saved = vi.fn();
  render(<EditOwnTransactionModal transactionId="t1" onClose={vi.fn()} onSaved={saved} />);
  fireEvent.click(await screen.findByRole("button", { name: "Lan" }));
  const lan = screen.getByLabelText("Số tiền của Lan");
  expect(lan.value).toBe("0");
  fireEvent.change(lan, { target: { value: "50" } });
  fireEvent.blur(lan);
  expect(screen.getByRole("button", { name: "Lưu thay đổi" }).disabled).toBe(true);
  fireEvent.change(screen.getByLabelText("Số tiền của Bạn"), { target: { value: "50" } });
  fireEvent.click(screen.getByRole("button", { name: "Lưu thay đổi" }));
  await waitFor(() => expect(transactionApi.update).toHaveBeenCalledWith("t1", { title: "Ăn tối", totalAmount: 100,
    sharingMembers: [{ id: "s1", shareAmount: 50, isPaid: true }, { userId: "lan", shareAmount: 50, isPaid: false }] }));
  expect(saved).toHaveBeenCalledOnce();
});

test("edit starts with saved shares and supports the creation form's amount expressions and equal split", async () => {
  transactionApi.getTransaction.mockResolvedValue({
    id: "t1", groupId: "g1", title: "Ăn tối", totalAmount: 100, payer: { id: "owner" },
    sharingMembers: [
      { id: "s1", userId: "owner", fullName: "Kai", shareAmount: 70, isPaid: true },
      { id: "s2", userId: "lan", fullName: "Lan", shareAmount: 30, isPaid: false },
    ],
  });
  groupApi.getMembers.mockResolvedValue([]);
  transactionApi.update.mockResolvedValue(undefined);
  render(<EditOwnTransactionModal transactionId="t1" groups={[{ id: "g1", name: "Nhóm chung" }]}
    onClose={vi.fn()} onSaved={vi.fn()} />);

  const ownerShare = await screen.findByLabelText("Số tiền của Kai");
  const lanShare = screen.getByLabelText("Số tiền của Lan");
  expect(ownerShare.value).toBe("70");
  expect(lanShare.value).toBe("30");
  expect(screen.getByLabelText("Nhóm chi tiêu").disabled).toBe(true);

  const total = screen.getByLabelText("Tổng số tiền");
  fireEvent.change(total, { target: { value: "100+1" } });
  expect(screen.getByTestId("amount-expression-preview").textContent).toBe("=101");
  expect(ownerShare.value).toBe("70");
  fireEvent.click(screen.getByRole("button", { name: /Chia đều/ }));
  expect(ownerShare.value).toBe("50");
  expect(lanShare.value).toBe("51");

  fireEvent.click(screen.getByLabelText("Đã trả: Lan"));
  fireEvent.click(screen.getByRole("button", { name: "Lan" }));
  expect(ownerShare.value).toBe("101");
  expect(screen.queryByLabelText("Số tiền của Lan")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Lưu thay đổi" }));
  await waitFor(() => expect(transactionApi.update).toHaveBeenCalledWith("t1", {
    title: "Ăn tối", totalAmount: 101,
    sharingMembers: [
      { id: "s1", shareAmount: 101, isPaid: true },
      { id: "s2", shareAmount: 0, isPaid: true },
    ],
  }));
});
