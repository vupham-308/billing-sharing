// @vitest-environment jsdom
import React, { useState } from "react";
import { afterEach, expect, test } from "vitest";
import { render, screen, fireEvent, waitFor, cleanup } from "@testing-library/react";
import useConfirmation from "./useConfirmation";
afterEach(cleanup);
function Example() {
  const { confirmAction, confirmationPopup } = useConfirmation();
  const [result, setResult] = useState("Chưa chọn");
  return <>{confirmationPopup}<button onClick={async () => setResult(await confirmAction("Xóa dữ liệu?", { title: "Xác nhận xóa" }) ? "Đồng ý" : "Đã hủy")}>Mở</button><p>{result}</p></>;
}
test("popup traps focus, Escape cancels and restores focus", async () => {
  render(<Example />);
  const opener = screen.getByRole("button", { name: "Mở" });
  opener.focus(); fireEvent.click(opener);
  const cancel = screen.getByRole("button", { name: "Hủy" });
  expect(document.activeElement).toBe(cancel);
  fireEvent.keyDown(document, { key: "Tab", shiftKey: true });
  expect(document.activeElement).toBe(screen.getByRole("button", { name: "Xác nhận" }));
  fireEvent.keyDown(document, { key: "Escape" });
  await screen.findByText("Đã hủy");
  expect(screen.queryByRole("alertdialog")).toBeNull();
  expect(document.activeElement).toBe(opener);
});
test("confirm resolves only after explicit acceptance", async () => {
  render(<Example />); fireEvent.click(screen.getByRole("button", { name: "Mở" }));
  expect(screen.getByText("Chưa chọn")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Xác nhận" }));
  await waitFor(() => expect(screen.getByText("Đồng ý")).toBeTruthy());
});
