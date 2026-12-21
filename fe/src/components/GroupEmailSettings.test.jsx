// @vitest-environment jsdom
import React from "react";
import { afterEach, test, expect, vi } from "vitest";
import { render, screen, fireEvent, cleanup, waitFor } from "@testing-library/react";
import GroupEmailSettings from "./GroupEmailSettings";
import { groupApi } from "../services/api";
vi.mock("../services/api", () => ({ groupApi: { updateEmailSettings: vi.fn() } }));
afterEach(() => { cleanup(); vi.clearAllMocks(); });
test("saves disabled email types to the selected group", async () => {
  groupApi.updateEmailSettings.mockResolvedValue({ disabledEmailTypes: ["DEBT_REMINDER"] });
  render(<GroupEmailSettings group={{ id: "g1", disabledEmailTypes: [] }} />);
  fireEvent.click(screen.getByText("Cài đặt email"));
  fireEvent.click(screen.getByRole("checkbox", { name: "Nhắc thanh toán hằng ngày" }));
  fireEvent.click(screen.getByText("Lưu cài đặt email"));
  await waitFor(() => expect(groupApi.updateEmailSettings).toHaveBeenCalledWith("g1", { disabledEmailTypes: ["DEBT_REMINDER"] }));
  expect(await screen.findByText("Đã lưu cài đặt email.")).toBeTruthy();
});
