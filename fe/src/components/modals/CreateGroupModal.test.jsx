// @vitest-environment jsdom
import React from "react";
import { afterEach, expect, test, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import CreateGroupModal from "./CreateGroupModal";

afterEach(cleanup);

test("create mode lets leader choose manual-only settlement and hides day picker", async () => {
  const onSubmit = vi.fn().mockResolvedValue(undefined);
  render(<CreateGroupModal isOpen onClose={vi.fn()} onSubmit={onSubmit} />);

  fireEvent.change(screen.getByPlaceholderText(/Du lịch Đà Lạt/i), {
    target: { value: "Nhóm Thủ Công" },
  });

  // Day picker is visible by default (Tự động hàng tháng)
  expect(screen.getByText("Ngày chốt sao kê hàng tháng")).toBeTruthy();

  // Switch to manual-only
  fireEvent.click(screen.getByRole("button", { name: /Chỉ tất toán thủ công/i }));
  expect(screen.queryByText("Ngày chốt sao kê hàng tháng")).toBeNull();

  fireEvent.click(screen.getByRole("button", { name: "Tạo nhóm" }));
  await waitFor(() =>
    expect(onSubmit).toHaveBeenCalledWith({
      name: "Nhóm Thủ Công",
      description: "",
      autoSettleMonthly: false,
      summaryDayOfMonth: [],
    })
  );
});

test("edit mode lets leader toggle from manual-only to monthly auto-settlement", async () => {
  const onSubmit = vi.fn().mockResolvedValue(undefined);
  const editingGroup = {
    id: "g1",
    name: "Nhóm Markettin",
    autoSettleMonthly: false,
    summaryDayOfMonth: [],
  };

  render(<CreateGroupModal isOpen editingGroup={editingGroup} onClose={vi.fn()} onSubmit={onSubmit} />);

  expect(screen.getByText(/Cài đặt tất toán · Nhóm Markettin/)).toBeTruthy();
  expect(screen.queryByPlaceholderText(/Du lịch Đà Lạt/i)).toBeNull();
  expect(screen.queryByText("Ngày chốt sao kê hàng tháng")).toBeNull();

  // Switch to auto-monthly
  fireEvent.click(screen.getByRole("button", { name: /Tự động hàng tháng/i }));
  expect(screen.getByText("Ngày chốt sao kê hàng tháng")).toBeTruthy();

  fireEvent.click(screen.getByRole("button", { name: "Ngày 1 & 15" }));
  fireEvent.click(screen.getByRole("button", { name: "Lưu cài đặt" }));

  await waitFor(() =>
    expect(onSubmit).toHaveBeenCalledWith({
      autoSettleMonthly: true,
      summaryDayOfMonth: [1, 15],
    })
  );
});
