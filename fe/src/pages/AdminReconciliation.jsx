import React, { useState } from "react";
import { Link } from "react-router-dom";
import { adminReconciliationApi } from "../services/api";
import { AdminPage, ReasonDialog, StatusBadge, date, money, useLoader } from "../components/admin/AdminCommon";

const SHARE_TYPES = {
  IN_COMPLETED_REQUEST: {
    title: "Bill chưa trả nằm trong yêu cầu đã hoàn tất",
    help: "Khoản tiền đã được thanh toán qua yêu cầu nhưng bill vẫn UNPAID (lỗi cấn trừ cũ). Nếu để nguyên, kỳ sao kê tới sẽ đòi lại. Đánh dấu đã trả không làm đổi số dư lưu.",
    tone: "rose",
  },
  MISSED_BY_STATEMENT: {
    title: "Bill tạo trước kỳ sao kê gần nhất nhưng không thuộc yêu cầu nào",
    help: "Kỳ sao kê tới sẽ đưa các bill này vào cấn trừ. Chỉ đánh dấu đã trả khi chắc chắn đã được thanh toán ngoài hệ thống.",
    tone: "amber",
  },
  DUPLICATE_ACTIVE_REQUEST: {
    title: "Bill nằm trong nhiều yêu cầu đang chờ",
    help: "Người nợ có thể bị đòi hai lần. Mở từng yêu cầu và hủy bớt một cụm.",
    tone: "rose",
  },
};

const INTERIM_TYPES = {
  RELATED_COMPLETED: "Yêu cầu liên quan đã hoàn tất nhưng giao dịch tạm chưa được xóa",
  RELATED_CANCELLED: "Yêu cầu liên quan đã bị hủy",
  RELATED_MISSING: "Yêu cầu liên quan không còn tồn tại",
  NO_RELATED: "Không gắn với yêu cầu nào",
};

const REQUEST_TYPES = {
  LEGACY_BREAKDOWN: "Dùng cơ chế cấn trừ cũ: khi hoàn tất sẽ không tạo giao dịch tạm. Nên hủy và tất toán lại.",
  PAID_SHARES_IN_ACTIVE: "Có bill đã đánh dấu trả trong yêu cầu đang chờ: thanh toán tiếp sẽ thành trả hai lần.",
};

const tones = { rose: "border-rose-200 bg-rose-50/50", amber: "border-amber-200 bg-amber-50/50", slate: "border-slate-200 bg-white" };

function Section({ title, count, tone = "slate", help, actions, children }) {
  return (
    <section className={`border rounded-2xl p-4 sm:p-5 space-y-3 ${count ? tones[tone] : tones.slate}`}>
      <div className="flex flex-wrap justify-between gap-3">
        <div>
          <h2 className="font-bold text-slate-900">{title} <span className={`ml-1 text-sm ${count ? "text-rose-700" : "text-emerald-700"}`}>({count})</span></h2>
          {help && <p className="text-sm text-slate-600 mt-1 max-w-3xl">{help}</p>}
        </div>
        {actions}
      </div>
      {count === 0 ? <p className="text-sm text-emerald-700">Không có vấn đề.</p> : children}
    </section>
  );
}

const th = "p-3 text-left text-xs font-semibold text-slate-500 whitespace-nowrap";
const td = "p-3 align-top";

export default function AdminReconciliation() {
  const { data, loading, error, reload } = useLoader(() => adminReconciliationApi.report(), []);
  const [selected, setSelected] = useState(new Set());
  const [dialog, setDialog] = useState(null);
  const [success, setSuccess] = useState("");

  const toggle = (id) => setSelected((prev) => {
    const next = new Set(prev);
    if (next.has(id)) next.delete(id); else next.add(id);
    return next;
  });
  const done = (message) => { setDialog(null); setSelected(new Set()); setSuccess(message); reload(); };

  const shareIssues = data?.shareIssues || [];
  const interims = data?.interimIssues || [];
  const balances = data?.balanceIssues || [];
  const requestIssues = data?.requestIssues || [];
  const blockingBeforeRecalc = shareIssues.filter((s) => s.type !== "DUPLICATE_ACTIVE_REQUEST").length + interims.length;
  const mismatchedUsers = [...new Set(balances.map((b) => b.userId))];
  const interimGroups = Object.values(interims.reduce((acc, item) => {
    (acc[item.transactionId] ||= { ...item, debtors: [] }).debtors.push(`${item.debtorName}: ${money(item.amount)}`);
    return acc;
  }, {}));

  return (
    <AdminPage title="Đối soát công nợ"
      description="Kiểm tra số dư lưu, bill chưa trả, yêu cầu thanh toán và giao dịch tạm cấn trừ có khớp nhau không. Nên xử lý theo thứ tự từ trên xuống: sửa bill trước, tính lại số dư sau cùng."
      actions={<button onClick={() => { setSuccess(""); reload(); }} className="px-4 py-2 rounded-xl bg-purple-100 text-purple-700 font-semibold">Làm mới</button>}>
      {success && <p role="status" className="text-emerald-700">{success}</p>}
      {error && <p role="alert" className="text-rose-700">{error}</p>}
      {loading && !data ? <p role="status">Đang đối soát...</p> : data && <>
        <p className="text-xs text-slate-500">Kiểm tra lúc {date(data.generatedAt)}</p>

        {Object.entries(SHARE_TYPES).map(([type, meta]) => {
          const items = shareIssues.filter((s) => s.type === type);
          const selectable = type !== "DUPLICATE_ACTIVE_REQUEST";
          const chosen = items.filter((s) => selected.has(s.shareId));
          return (
            <Section key={type} title={meta.title} count={items.length} tone={meta.tone} help={meta.help}
              actions={selectable && items.length > 0 && <button disabled={!chosen.length}
                onClick={() => setDialog({ kind: "markPaid", items: chosen })}
                className="self-start px-3 py-2 rounded-lg bg-emerald-600 text-white text-sm font-semibold disabled:opacity-40">
                Đánh dấu đã trả ({chosen.length})</button>}>
              <div className="overflow-x-auto bg-white rounded-xl border border-slate-200">
                <table className="w-full text-sm">
                  <thead className="bg-slate-50"><tr>
                    {selectable && <th className={th}><input type="checkbox" aria-label="Chọn tất cả"
                      checked={chosen.length === items.length}
                      onChange={(e) => setSelected((prev) => {
                        const next = new Set(prev);
                        items.forEach((s) => (e.target.checked ? next.add(s.shareId) : next.delete(s.shareId)));
                        return next;
                      })} /></th>}
                    {["Hóa đơn", "Nhóm", "Người nợ → người trả", "Số tiền", "Ngày tạo", "Yêu cầu"].map((h) => <th key={h} className={th}>{h}</th>)}
                  </tr></thead>
                  <tbody className="divide-y divide-slate-100">{items.map((s) => (
                    <tr key={`${type}-${s.shareId}`}>
                      {selectable && <td className={td}><input type="checkbox" aria-label={`Chọn ${s.title} của ${s.debtorName}`}
                        checked={selected.has(s.shareId)} onChange={() => toggle(s.shareId)} /></td>}
                      <td className={td}><Link to={`/admin/transactions?search=${encodeURIComponent(s.title)}`} className="font-medium text-indigo-700">{s.title}</Link></td>
                      <td className={td}>{s.groupName}</td>
                      <td className={td}>{s.debtorName} → {s.payerName}</td>
                      <td className={`${td} whitespace-nowrap font-semibold`}>{money(s.amount)}</td>
                      <td className={`${td} whitespace-nowrap`}>{date(s.createdAt)}</td>
                      <td className={td}>{s.paymentRequestIds.length ? s.paymentRequestIds.map((id) => (
                        <Link key={id} to={`/admin/payment-requests/${id}`} className="block text-indigo-700">Xem yêu cầu</Link>)) : "—"}</td>
                    </tr>))}
                  </tbody>
                </table>
              </div>
            </Section>
          );
        })}

        <Section title="Giao dịch tạm cấn trừ bị treo" count={interimGroups.length} tone="rose"
          help="Giao dịch tạm chỉ tự xóa khi yêu cầu liên quan hoàn tất. Các giao dịch dưới đây không còn yêu cầu nào để tự xóa, khiến số dư suy ra từ bill bị lệch. Xóa không làm đổi số dư lưu.">
          <ul className="space-y-2">{interimGroups.map((item) => (
            <li key={item.transactionId} className="bg-white border border-slate-200 rounded-xl p-3 flex flex-wrap justify-between gap-3 text-sm">
              <div>
                <p className="font-semibold">{item.title}</p>
                <p className="text-slate-600">{item.groupName} · Người trả: {item.payerName} · {item.debtors.join(", ")}</p>
                <p className="text-xs text-slate-500 mt-1">{INTERIM_TYPES[item.type]} · {date(item.createdAt)}
                  {item.relatedPaymentRequestId && item.type !== "RELATED_MISSING" && <> · <Link className="text-indigo-700" to={`/admin/payment-requests/${item.relatedPaymentRequestId}`}>Yêu cầu liên quan</Link></>}</p>
              </div>
              <button onClick={() => setDialog({ kind: "deleteInterim", item })} className="self-start text-rose-700 font-semibold">Xóa giao dịch tạm</button>
            </li>))}
          </ul>
        </Section>

        <Section title="Yêu cầu thanh toán cần chú ý" count={requestIssues.length} tone="amber">
          <ul className="space-y-2">{requestIssues.map((r) => (
            <li key={`${r.type}-${r.paymentRequestId}`} className="bg-white border border-slate-200 rounded-xl p-3 text-sm flex flex-wrap justify-between gap-3">
              <div>
                <p className="font-semibold">{r.debtorName} → {r.creditorName} · {money(r.amount)} <StatusBadge status={r.status} /></p>
                <p className="text-slate-600">{r.groupName} · {date(r.createdAt)}</p>
                <p className="text-xs text-amber-800 mt-1">{REQUEST_TYPES[r.type]}</p>
              </div>
              <Link to={`/admin/payment-requests/${r.paymentRequestId}`} className="self-start text-indigo-700 font-semibold">Mở yêu cầu</Link>
            </li>))}
          </ul>
        </Section>

        <Section title="Số dư lưu khác số dư suy ra từ bill chưa trả" count={balances.length} tone="rose"
          help="Số dư suy ra = tổng bill chưa trả (kể cả giao dịch tạm). Lệch thường do thanh toán đồng thời hoặc dữ liệu bill sai."
          actions={balances.length > 0 && <button onClick={() => setDialog({ kind: "recalc" })}
            className="self-start px-3 py-2 rounded-lg bg-indigo-600 text-white text-sm font-semibold">Tính lại số dư ({mismatchedUsers.length} người)</button>}>
          <div className="overflow-x-auto bg-white rounded-xl border border-slate-200">
            <table className="w-full text-sm">
              <thead className="bg-slate-50"><tr>{["Người dùng", "Phạm vi", "Số dư lưu", "Suy ra từ bill", "Chênh lệch"].map((h) => <th key={h} className={th}>{h}</th>)}</tr></thead>
              <tbody className="divide-y divide-slate-100">{balances.map((b) => (
                <tr key={`${b.userId}-${b.groupId || "all"}`}>
                  <td className={td}><Link to={`/admin/users?focus=${b.userId}`} className="font-medium text-indigo-700">{b.userName}</Link><p className="text-xs text-slate-500">{b.email}</p></td>
                  <td className={td}>{b.groupName || "Tổng mọi nhóm"}</td>
                  <td className={`${td} whitespace-nowrap`}>{money(b.stored)}</td>
                  <td className={`${td} whitespace-nowrap`}>{money(b.derived)}</td>
                  <td className={`${td} whitespace-nowrap font-semibold text-rose-700`}>{money(b.stored - b.derived)}</td>
                </tr>))}
              </tbody>
            </table>
          </div>
        </Section>
      </>}

      {dialog?.kind === "markPaid" && <ReasonDialog title="Đánh dấu bill đã trả" confirmLabel="Đánh dấu đã trả"
        onClose={() => setDialog(null)}
        onConfirm={async (reason) => {
          await adminReconciliationApi.markPaid(dialog.items.map((s) => s.shareId), reason);
          done(`Đã đánh dấu ${dialog.items.length} bill là đã trả.`);
        }}>
        <p>{dialog.items.length} bill, tổng {money(dialog.items.reduce((sum, s) => sum + s.amount, 0))}.</p>
        <p>Số dư lưu không thay đổi. Sau khi đánh dấu, phần số dư lệch tương ứng sẽ tự khớp.</p>
      </ReasonDialog>}
      {dialog?.kind === "deleteInterim" && <ReasonDialog title="Xóa giao dịch tạm" danger confirmLabel="Xóa"
        onClose={() => setDialog(null)}
        onConfirm={async (reason) => {
          await adminReconciliationApi.deleteInterim(dialog.item.transactionId, reason);
          done("Đã xóa giao dịch tạm.");
        }}>
        <p><strong>{dialog.item.title}</strong>: {dialog.item.debtors.join(", ")}.</p>
        <p>Không thể hoàn tác; nội dung được lưu trong nhật ký.</p>
      </ReasonDialog>}
      {dialog?.kind === "recalc" && <ReasonDialog title="Tính lại số dư" confirmLabel="Tính lại"
        onClose={() => setDialog(null)}
        onConfirm={async (reason) => {
          const changes = await adminReconciliationApi.recalculate(mismatchedUsers, reason);
          done(`Đã cập nhật ${changes.length} số dư.`);
        }}>
        <p>Ghi đè số dư lưu của {mismatchedUsers.length} người bằng số dư suy ra từ bill chưa trả.</p>
        {blockingBeforeRecalc > 0 && <p className="text-rose-700 font-medium">Còn {blockingBeforeRecalc} vấn đề về bill hoặc giao dịch tạm ở trên. Khi bill còn sai, tính lại sẽ làm số dư sai theo. Nên xử lý các mục đó trước.</p>}
      </ReasonDialog>}
    </AdminPage>
  );
}
