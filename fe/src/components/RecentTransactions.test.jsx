// @vitest-environment jsdom
import React from "react";
import { test, expect, vi, afterEach } from "vitest";
import { render, screen, fireEvent, cleanup } from "@testing-library/react";
import RecentTransactions from "./RecentTransactions";
afterEach(cleanup);
test("group filter lists all groups, selects by ID and resets scope", () => {
  const select = vi.fn();
  render(<RecentTransactions groups={[{ id: "a", name: "Nhóm A" }, { id: "b", name: "Nhóm B" }]}
    selectedGroupId="a" onSelectGroup={select} />);
  expect(screen.getByRole("combobox", { name: "Lọc theo nhóm" }).value).toBe("a");
  fireEvent.change(screen.getByRole("combobox", { name: "Lọc theo nhóm" }), { target: { value: "b" } });
  expect(select).toHaveBeenCalledWith("b");
  fireEvent.change(screen.getByRole("combobox", { name: "Lọc theo nhóm" }), { target: { value: "" } });
  expect(select).toHaveBeenCalledWith(null);
});

test("only invoices created by the current user show edit and delete actions", () => {
  const edit = vi.fn(), remove = vi.fn();
  const mine = { id: "mine", title: "Của mình", payerId: "me", totalAmount: 100, sharingMembers: [] };
  const other = { id: "other", title: "Của người khác", payerId: "someone", totalAmount: 100, sharingMembers: [] };
  render(<RecentTransactions currentUserId="me" transactions={[mine, other]} onEditTransaction={edit} onDeleteTransaction={remove} />);
  fireEvent.click(screen.getByText("Của người khác"));
  expect(screen.queryByRole("button", { name: "Sửa hóa đơn" })).toBeNull();
  fireEvent.click(screen.getByText("Của mình"));
  fireEvent.click(screen.getByRole("button", { name: "Sửa hóa đơn" }));
  fireEvent.click(screen.getByRole("button", { name: "Xóa hóa đơn" }));
  expect(edit).toHaveBeenCalledWith(mine);
  expect(remove).toHaveBeenCalledWith(mine);
});
