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
  const lan = await screen.findByLabelText("Lan");
  expect(lan.value).toBe("0");
  fireEvent.change(lan, { target: { value: "50" } });
  expect(screen.getByRole("button", { name: "Lưu thay đổi" }).disabled).toBe(true);
  fireEvent.change(screen.getByLabelText("Bạn"), { target: { value: "50" } });
  fireEvent.click(screen.getByRole("button", { name: "Lưu thay đổi" }));
  await waitFor(() => expect(transactionApi.update).toHaveBeenCalledWith("t1", { title: "Ăn tối", totalAmount: 100,
    sharingMembers: [{ id: "s1", shareAmount: 50, isPaid: true }, { userId: "lan", shareAmount: 50, isPaid: false }] }));
  expect(saved).toHaveBeenCalledOnce();
});
