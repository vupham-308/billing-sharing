import React, { useEffect, useState } from "react";
import { Link, useParams } from "react-router-dom";
import { adminPaymentRequestApi, adminTransactionApi } from "../services/api";
import { AdminPage, Pager, ReasonDialog, StatusBadge, date, money, useLoader } from "../components/admin/AdminCommon";

const th = "p-3 text-left text-xs font-semibold text-slate-500 whitespace-nowrap";
const td = "p-3 align-top";

function RequestList() {
  const [groups, setGroups] = useState([]);
  const [filters, setFilters] = useState({ groupId: "", status: "", search: "" });
  const [draft, setDraft] = useState("");
  const [page, setPage] = useState(0);
  useEffect(() => { adminTransactionApi.groups().then(setGroups).catch(() => setGroups([])); }, []);
  const { data, loading, error, reload } = useLoader(() => {
    const params = { page, size: 20 };
    Object.entries(filters).forEach(([k, v]) => { if (v) params[k] = v; });
    return adminPaymentRequestApi.list(params);
  }, [filters, page]);
  const filter = (key, value) => { setPage(0); setFilters((prev) => ({ ...prev, [key]: value })); };

  return (
    <AdminPage title="Yêu cầu thanh toán"
      description="Mọi yêu cầu thanh toán trong hệ thống, kể cả yêu cầu đã hoàn tất. Mở chi tiết để xem công thức cấn trừ, bill đi kèm, giao dịch tạm và thao tác thủ công."
      actions={<button onClick={reload} className="px-4 py-2 rounded-xl bg-purple-100 text-purple-700 font-semibold">Làm mới</button>}>
      <form onSubmit={(e) => { e.preventDefault(); filter("search", draft.trim()); }}
        className="bg-white border border-slate-200 rounded-2xl p-4 grid gap-4 sm:grid-cols-3">
        <label className="text-sm text-slate-600">Nhóm
          <select value={filters.groupId} onChange={(e) => filter("groupId", e.target.value)} className="block w-full border border-slate-200 rounded-lg p-2 mt-1">
            <option value="">Tất cả nhóm</option>
            {groups.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
          </select>
        </label>
        <label className="text-sm text-slate-600">Trạng thái
          <select value={filters.status} onChange={(e) => filter("status", e.target.value)} className="block w-full border border-slate-200 rounded-lg p-2 mt-1">
            <option value="">Tất cả</option>
            <option value="PENDING">Chờ thanh toán</option>
            <option value="WAITING_APPROVE">Chờ xác nhận</option>
            <option value="COMPLETED">Đã hoàn tất</option>
            <option value="CANCELLED">Đã hủy</option>
          </select>
        </label>
        <div><label htmlFor="pr-search" className="text-sm text-slate-600">Tìm người nợ, người nhận hoặc mã</label>
          <div className="flex gap-2 mt-1"><input id="pr-search" value={draft} onChange={(e) => setDraft(e.target.value)} className="min-w-0 w-full border border-slate-200 rounded-lg p-2" />
            <button className="px-3 rounded-lg bg-indigo-600 text-white">Tìm</button></div></div>
      </form>
      {error && <p role="alert" className="text-rose-700">{error}</p>}
      {loading && !data ? <p role="status">Đang tải yêu cầu...</p> : data && <>
        <p className="text-sm text-slate-600">{data.totalElements} yêu cầu</p>
        {data.content.length === 0 ? <p className="bg-white p-6 rounded-2xl border border-slate-200">Không có yêu cầu phù hợp.</p> :
          <div className="bg-white border border-slate-200 rounded-2xl overflow-x-auto">
            <table className="w-full text-sm">
              <thead className="bg-slate-50"><tr>{["Người nợ → người nhận", "Nhóm", "Số tiền", "Trạng thái", "Tạo lúc", ""].map((h) => <th key={h} className={th}>{h}</th>)}</tr></thead>
              <tbody className="divide-y divide-slate-100">{data.content.map((r) => (
                <tr key={r.id}>
                  <td className={td}><p className="font-medium">{r.debtorName} → {r.creditorName}</p>
                    <p className="text-xs text-slate-500">{r.identify || "—"}{r.netting ? " · Có cấn trừ" : ""}{r.interimPlanCount ? ` · ${r.interimPlanCount} kế hoạch tạm` : ""}</p></td>
                  <td className={td}>{r.groupName || "—"}</td>
                  <td className={`${td} whitespace-nowrap font-semibold`}>{money(r.amount)}</td>
                  <td className={td}><StatusBadge status={r.status} /></td>
                  <td className={`${td} whitespace-nowrap`}>{date(r.createdAt)}</td>
                  <td className={td}><Link to={`/admin/payment-requests/${r.id}`} className="text-indigo-700 font-semibold">Chi tiết</Link></td>
                </tr>))}
              </tbody>
            </table>
          </div>}
        <Pager page={page} totalPages={data.totalPages} onChange={setPage} />
      </>}
    </AdminPage>
  );
}

function RequestDetail({ id }) {
  const { data, loading, error, reload } = useLoader(() => adminPaymentRequestApi.detail(id), [id]);
  const [dialog, setDialog] = useState(null);
  const [success, setSuccess] = useState("");
  const [nextStatus, setNextStatus] = useState("PENDING");
  const r = data?.request;
  const b = data?.breakdown;

  return (
    <AdminPage title="Chi tiết yêu cầu thanh toán"
      actions={<>
        <Link to="/admin/payment-requests" className="px-4 py-2 rounded-xl border bg-white font-semibold text-slate-700">Danh sách</Link>
        <button onClick={reload} className="px-4 py-2 rounded-xl bg-purple-100 text-purple-700 font-semibold">Làm mới</button>
      </>}>
      {success && <p role="status" className="text-emerald-700">{success}</p>}
      {error && <p role="alert" className="text-rose-700">{error}</p>}
      {loading && !data ? <p role="status">Đang tải...</p> : data && <>
        <section className="bg-white border border-slate-200 rounded-2xl p-5 grid gap-4 sm:grid-cols-2 lg:grid-cols-4 text-sm">
          <div><p className="text-xs text-slate-500">Người nợ → người nhận</p><p className="font-semibold">{r.debtorName} → {r.creditorName}</p></div>
          <div><p className="text-xs text-slate-500">Số tiền</p><p className="font-bold text-lg">{money(r.amount)}</p></div>
          <div><p className="text-xs text-slate-500">Trạng thái</p><StatusBadge status={r.status} />{r.completedAt && <p className="text-xs text-slate-500 mt-1">{date(r.completedAt)}</p>}</div>
          <div><p className="text-xs text-slate-500">Nhóm · mã</p><p>{r.groupName || "—"} · {r.identify || "—"}</p><p className="text-xs text-slate-500">Tạo {date(r.createdAt)}</p></div>
          {data.note && <p className="sm:col-span-2 lg:col-span-4 text-slate-600">Ghi chú: {data.note}</p>}
        </section>

        <section className="bg-white border border-slate-200 rounded-2xl p-5 space-y-3">
          <h2 className="font-bold">Đổi trạng thái yêu cầu</h2>
          <div className="flex flex-wrap gap-3">
            <select aria-label="Trạng thái mới" value={nextStatus} onChange={(e) => setNextStatus(e.target.value)} className="border rounded-lg p-2">
              <option value="PENDING">Chờ thanh toán</option><option value="WAITING_APPROVE">Chờ xác nhận</option>
              <option value="COMPLETED">Đã hoàn tất</option><option value="CANCELLED">Đã hủy</option>
            </select>
            <button disabled={nextStatus === r.status} onClick={() => setDialog("status")} className="bg-indigo-600 text-white px-4 py-2 rounded-lg disabled:opacity-40">Đổi trạng thái</button>
          </div>
        </section>

        {r.status === "CANCELLED" && <p className="bg-slate-100 border border-slate-200 rounded-2xl p-4 text-sm text-slate-600">
          Yêu cầu đã bị hủy. Các bill bên dưới không còn thuộc yêu cầu đang chờ nào và được cấn trừ lại ở kỳ sao kê sau. Lý do hủy xem trong <Link to={`/admin/audit-logs?targetId=${r.id}`} className="text-indigo-700 font-semibold">Nhật ký</Link>.
        </p>}

        {(r.status === "PENDING" || r.status === "WAITING_APPROVE") && <section className="bg-white border border-slate-200 rounded-2xl p-5 space-y-3">
          <h2 className="font-bold">Thao tác thủ công</h2>
          <div className="flex flex-wrap gap-3">
            <button onClick={() => setDialog("complete")} className="px-4 py-2 rounded-lg bg-emerald-600 text-white font-semibold">Xác nhận đã nhận tiền</button>
            <button disabled={data.cancelBlockers.length > 0} onClick={() => setDialog("cancel")}
              className="px-4 py-2 rounded-lg bg-rose-600 text-white font-semibold disabled:opacity-40">
              Hủy {data.cancelGroup.length > 1 ? `cả cụm (${data.cancelGroup.length} yêu cầu)` : "yêu cầu"}</button>
          </div>
          {data.cancelBlockers.length > 0 && <ul className="text-sm text-rose-700 list-disc pl-5">
            {data.cancelBlockers.map((m) => <li key={m}>Không thể hủy: {m}</li>)}</ul>}
          {data.cancelGroup.length > 1 && <div className="text-sm text-slate-600">
            <p>Yêu cầu này liên kết với các yêu cầu khác qua kế hoạch giao dịch tạm nên chỉ hủy được cả cụm:</p>
            <ul className="mt-1 space-y-1">{data.cancelGroup.map((g) => <li key={g.id}>
              <Link to={`/admin/payment-requests/${g.id}`} className="text-indigo-700">{g.debtorName} → {g.creditorName} · {money(g.amount)}</Link> <StatusBadge status={g.status} /></li>)}</ul>
          </div>}
        </section>}

        {b && <section className="bg-white border border-slate-200 rounded-2xl p-5 space-y-2 text-sm">
          <h2 className="font-bold">Công thức</h2>
          {b.periodTitle && <p className="text-slate-500">{b.periodTitle}</p>}
          <p className="font-mono bg-slate-50 rounded-lg p-3 break-words">{b.formula || "—"}</p>
          {b.nettingDetailNote && <p className="text-purple-800">{b.nettingDetailNote}</p>}
          <dl className="grid gap-2 sm:grid-cols-3 lg:grid-cols-6 pt-2">
            {[["Nợ gốc", b.grossDebt], ["Cấn trừ chiều ngược", b.nettedCredit], ["Nhận nợ thay", b.transferredDebtAmount],
              ["Được trả thay", b.offsetCreditAmount], ["Cấn trừ nợ vòng", b.cycleOffsetAmount], ["Thực chuyển", b.netAmount]]
              .map(([label, value]) => <div key={label}><dt className="text-xs text-slate-500">{label}</dt><dd className="font-semibold">{money(value)}</dd></div>)}
          </dl>
          {b.transferredDebtorName && <p className="text-slate-600">Liên đới: {b.transferredDebtorName}</p>}
        </section>}

        <section className="bg-white border border-slate-200 rounded-2xl overflow-x-auto">
          <h2 className="font-bold p-5 pb-2">Bill trong yêu cầu ({data.shares.length})</h2>
          <table className="w-full text-sm">
            <thead className="bg-slate-50"><tr>{["Hóa đơn", "Người nợ → người trả", "Số tiền", "Trạng thái"].map((h) => <th key={h} className={th}>{h}</th>)}</tr></thead>
            <tbody className="divide-y divide-slate-100">{data.shares.map((s) => (
              <tr key={s.shareId}>
                <td className={td}><Link to={`/admin/transactions?search=${encodeURIComponent(s.title)}`} className="text-indigo-700">{s.title}</Link>
                  <p className="text-xs text-slate-500">{date(s.transactionCreatedAt)}{s.isAdjustment ? " · Điều chỉnh" : ""}</p></td>
                <td className={td}>{s.debtorName} → {s.payerName}</td>
                <td className={`${td} whitespace-nowrap`}>{money(s.amount)}</td>
                <td className={td}><span className={s.isPaid ? "text-emerald-700" : "text-amber-700"}>{s.isPaid ? "Đã trả" : "Chưa trả"}</span></td>
              </tr>))}
            </tbody>
          </table>
        </section>

        <section className="bg-white border border-slate-200 rounded-2xl p-5 space-y-3 text-sm">
          <h2 className="font-bold">Kế hoạch giao dịch tạm ({data.interimPlans.length})</h2>
          <p className="text-slate-500">Khi yêu cầu này hoàn tất trước yêu cầu đối ứng, hệ thống tạo giao dịch tạm để số dư khớp; giao dịch tạm tự xóa khi yêu cầu đối ứng hoàn tất.</p>
          {data.interimPlans.length === 0 ? <p className="text-slate-500">Không có.</p> :
            <ul className="space-y-2">{data.interimPlans.map((p, i) => <li key={i} className="border rounded-xl p-3">
              <p><strong>{p.debtorName}</strong> nợ <strong>{p.payerName}</strong> {money(p.amount)}</p>
              <p className="text-slate-600">Chờ: {p.counterpartId ? <Link to={`/admin/payment-requests/${p.counterpartId}`} className="text-indigo-700">{p.counterpartDebtor} → {p.counterpartCreditor}</Link> : "—"} <StatusBadge status={p.counterpartStatus} /></p>
            </li>)}</ul>}
          <h2 className="font-bold pt-2">Giao dịch tạm đang chờ yêu cầu này ({data.waitingInterims.length})</h2>
          {data.waitingInterims.length === 0 ? <p className="text-slate-500">Không có.</p> :
            <ul className="space-y-2">{data.waitingInterims.map((t) => <li key={`${t.transactionId}-${t.debtorName}`} className="border rounded-xl p-3">
              <p className="font-medium">{t.title}</p>
              <p className="text-slate-600">{t.debtorName} nợ {t.payerName} {money(t.amount)} · {t.isPaid ? "Đã trả" : "Chưa trả"} · {date(t.createdAt)}</p>
            </li>)}</ul>}
        </section>
      </>}

      {dialog === "status" && <ReasonDialog title="Đổi trạng thái yêu cầu thanh toán" confirmLabel="Lưu trạng thái"
        onClose={() => setDialog(null)} onConfirm={async (reason) => {
          await adminPaymentRequestApi.changeStatus(id, nextStatus, reason);
          setDialog(null); setSuccess("Đã cập nhật trạng thái yêu cầu."); reload();
        }}>
        <p>Chuyển {r.status} → {nextStatus}. Hệ thống cập nhật bill, số dư và giao dịch tạm tương ứng. Hủy có thể áp dụng cho cả cụm cấn trừ liên quan.</p>
      </ReasonDialog>}
      {dialog === "complete" && <ReasonDialog title="Xác nhận đã nhận tiền" confirmLabel="Xác nhận"
        onClose={() => setDialog(null)}
        onConfirm={async (reason) => {
          await adminPaymentRequestApi.complete(id, reason);
          setDialog(null); setSuccess("Đã hoàn tất yêu cầu."); reload();
        }}>
        <p>Hoàn tất yêu cầu <strong>{r.debtorName} → {r.creditorName}</strong> {money(r.amount)} như khi người nhận bấm xác nhận: đánh dấu bill đã trả, cập nhật số dư, tạo/xóa giao dịch tạm và gửi email cho người nợ.</p>
        <p>Chỉ dùng khi chắc chắn tiền đã được chuyển (tiền mặt, webhook lỗi...).</p>
      </ReasonDialog>}
      {dialog === "cancel" && <ReasonDialog title="Hủy yêu cầu thanh toán" danger confirmLabel="Hủy yêu cầu"
        onClose={() => setDialog(null)}
        onConfirm={async (reason) => {
          await adminPaymentRequestApi.cancel(id, reason);
          setDialog(null); setSuccess(`Đã hủy ${data.cancelGroup.length} yêu cầu.`); reload();
        }}>
        <p>{data.cancelGroup.length} yêu cầu sẽ chuyển sang “Đã hủy” và không thanh toán được nữa (kể cả qua SePay). Các bill được cấn trừ lại ở kỳ sao kê sau.</p>
        {data.cancelGroup.some((g) => g.status === "WAITING_APPROVE") &&
          <p className="text-rose-700 font-medium">Có yêu cầu đang “Chờ xác nhận”: người nợ báo đã chuyển tiền. Kiểm tra sao kê ngân hàng trước khi hủy.</p>}
      </ReasonDialog>}
    </AdminPage>
  );
}

export default function AdminPaymentRequests() {
  const { id } = useParams();
  return id ? <RequestDetail id={id} /> : <RequestList />;
}
