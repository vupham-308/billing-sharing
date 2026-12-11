import React, { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { adminStatementApi, adminTransactionApi } from "../services/api";
import { AdminPage, ReasonDialog, StatusBadge, date, errorMessage, money, useLoader } from "../components/admin/AdminCommon";

const th = "p-3 text-left text-xs font-semibold text-slate-500 whitespace-nowrap";
const td = "p-3 align-top";

function parseSnapshot(json) {
  try { const value = JSON.parse(json || "{}"); return Array.isArray(value) ? { items: value } : value; }
  catch { return { items: [] }; }
}

export default function AdminStatements() {
  const [groups, setGroups] = useState([]);
  const [groupId, setGroupId] = useState("");
  const [openPeriod, setOpenPeriod] = useState(null);
  const [preview, setPreview] = useState(null);
  const [previewing, setPreviewing] = useState(false);
  const [settling, setSettling] = useState(false);
  const [message, setMessage] = useState({ type: "", text: "" });

  useEffect(() => {
    adminTransactionApi.groups().then((items) => { setGroups(items); if (items.length) setGroupId(items[0].id); })
      .catch(() => setMessage({ type: "error", text: "Không thể tải danh sách nhóm." }));
  }, []);
  const periods = useLoader(() => (groupId ? adminStatementApi.list(groupId) : Promise.resolve([])), [groupId]);
  const detail = useLoader(() => (openPeriod ? adminStatementApi.detail(openPeriod) : Promise.resolve(null)), [openPeriod]);
  const snapshot = detail.data ? parseSnapshot(detail.data.snapshotJson) : null;

  const selectGroup = (id) => { setGroupId(id); setOpenPeriod(null); setPreview(null); setMessage({ type: "", text: "" }); };
  const runPreview = async () => {
    setPreviewing(true); setMessage({ type: "", text: "" });
    try { setPreview(await adminStatementApi.preview(groupId)); }
    catch (err) { setMessage({ type: "error", text: errorMessage(err, "Không thể xem trước.") }); }
    finally { setPreviewing(false); }
  };

  return (
    <AdminPage title="Kỳ sao kê"
      description="Xem lịch sử các kỳ sao kê của từng nhóm, xem trước kết quả cấn trừ (không lưu, không gửi email) và tất toán nhóm thay trưởng nhóm.">
      <div className="bg-white border border-slate-200 rounded-2xl p-4 flex flex-wrap items-end gap-3">
        <label className="text-sm text-slate-600 min-w-60">Nhóm
          <select value={groupId} onChange={(e) => selectGroup(e.target.value)} className="block w-full border border-slate-200 rounded-lg p-2 mt-1">
            {groups.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
          </select>
        </label>
        <button disabled={!groupId || previewing} onClick={runPreview} className="px-4 py-2 rounded-lg bg-indigo-100 text-indigo-800 font-semibold disabled:opacity-40">
          {previewing ? "Đang tính..." : "Xem trước cấn trừ"}</button>
        <button disabled={!groupId} onClick={() => setSettling(true)} className="px-4 py-2 rounded-lg bg-indigo-600 text-white font-semibold disabled:opacity-40">Tất toán ngay</button>
      </div>
      {message.text && <p role={message.type === "error" ? "alert" : "status"} className={message.type === "error" ? "text-rose-700" : "text-emerald-700"}>{message.text}</p>}

      {preview && <section className="bg-indigo-50/60 border border-indigo-200 rounded-2xl p-5 space-y-3">
        <div className="flex flex-wrap justify-between gap-2">
          <h2 className="font-bold">Xem trước: {preview.groupName} tại {date(preview.asOf)}</h2>
          <button onClick={() => setPreview(null)} className="text-sm text-slate-600">Đóng</button>
        </div>
        <p className="text-sm text-slate-600">Chưa lưu gì. {preview.existingActiveRequests} yêu cầu đang chờ từ kỳ trước sẽ giữ nguyên.
          {" "}{preview.newRequests.length ? `Sẽ tạo ${preview.newRequests.length} yêu cầu mới, tổng ${money(preview.totalAmount)}.` : "Không có yêu cầu mới."}</p>
        {preview.newRequests.length > 0 && <div className="bg-white rounded-xl border overflow-x-auto">
          <table className="w-full text-sm">
            <thead className="bg-slate-50"><tr>{["Người nợ → người nhận", "Thực chuyển", "Nợ gốc", "Công thức", "Bill"].map((h) => <th key={h} className={th}>{h}</th>)}</tr></thead>
            <tbody className="divide-y divide-slate-100">{preview.newRequests.map((r, i) => <tr key={i}>
              <td className={td}>{r.debtorName} → {r.creditorName}</td>
              <td className={`${td} font-semibold whitespace-nowrap`}>{money(r.amount)}</td>
              <td className={`${td} whitespace-nowrap`}>{money(r.grossDebt)}</td>
              <td className={td}><p className="font-mono text-xs break-words">{r.formula}</p>{r.nettingDetailNote && <p className="text-xs text-purple-800 mt-1">{r.nettingDetailNote}</p>}</td>
              <td className={td}>{r.billCount}{r.interimPlanCount ? ` · ${r.interimPlanCount} kế hoạch tạm` : ""}</td>
            </tr>)}</tbody>
          </table>
        </div>}
      </section>}

      <section className="bg-white border border-slate-200 rounded-2xl overflow-x-auto">
        <h2 className="font-bold p-5 pb-2">Các kỳ đã chốt</h2>
        {periods.error && <p role="alert" className="text-rose-700 px-5">{periods.error}</p>}
        {periods.loading && !periods.data ? <p role="status" className="px-5 pb-5">Đang tải...</p> :
          !periods.data?.length ? <p className="px-5 pb-5 text-slate-500">Nhóm chưa có kỳ sao kê nào.</p> :
          <table className="w-full text-sm">
            <thead className="bg-slate-50"><tr>{["Kỳ", "Khoảng thời gian", "Chốt lúc", ""].map((h) => <th key={h} className={th}>{h}</th>)}</tr></thead>
            <tbody className="divide-y divide-slate-100">{periods.data.map((p) => <tr key={p.id} className={openPeriod === p.id ? "bg-purple-50" : ""}>
              <td className={`${td} font-semibold`}>#{p.periodNumber}</td>
              <td className={td}>{p.title}</td>
              <td className={`${td} whitespace-nowrap`}>{date(p.processedAt)}</td>
              <td className={td}><button onClick={() => setOpenPeriod(openPeriod === p.id ? null : p.id)} className="text-indigo-700 font-semibold">{openPeriod === p.id ? "Ẩn" : "Xem snapshot"}</button></td>
            </tr>)}</tbody>
          </table>}
      </section>

      {openPeriod && <section className="bg-white border border-slate-200 rounded-2xl p-5 space-y-3">
        {detail.loading ? <p role="status">Đang tải snapshot...</p> : detail.error ? <p role="alert" className="text-rose-700">{detail.error}</p> : snapshot && <>
          <h2 className="font-bold">Snapshot kỳ #{detail.data.period.periodNumber} · {detail.data.groupName}</h2>
          <p className="text-sm text-slate-600">Tổng chờ thanh toán lúc chốt: {money(snapshot.totalPendingAmount)}. Trạng thái dưới đây là lúc chốt kỳ, không phải hiện tại.</p>
          <div className="overflow-x-auto border rounded-xl">
            <table className="w-full text-sm">
              <thead className="bg-slate-50"><tr>{["Người nợ → người nhận", "Số tiền", "Trạng thái lúc chốt", ""].map((h) => <th key={h} className={th}>{h}</th>)}</tr></thead>
              <tbody className="divide-y divide-slate-100">{(snapshot.items || []).map((item) => <tr key={item.requestId}>
                <td className={td}>{item.debtorName} → {item.creditorName}</td>
                <td className={`${td} whitespace-nowrap`}>{money(item.amount)}</td>
                <td className={td}><StatusBadge status={item.status} /></td>
                <td className={td}><Link to={`/admin/payment-requests/${item.requestId}`} className="text-indigo-700">Yêu cầu hiện tại</Link></td>
              </tr>)}</tbody>
            </table>
          </div>
          <p className="text-xs text-slate-500">Email sao kê của kỳ được gửi qua <Link to="/admin/outbox" className="text-indigo-700">Email Outbox</Link>; gửi lại tại đó nếu cần.</p>
        </>}
      </section>}

      {settling && <ReasonDialog title="Tất toán nhóm ngay" confirmLabel="Tất toán"
        onClose={() => setSettling(false)}
        onConfirm={async (reason) => {
          const result = await adminStatementApi.settle(groupId, reason);
          setSettling(false); setPreview(null);
          setMessage({ type: "ok", text: `Đã tất toán ${result.groupName}: tạo ${result.paymentRequestsCreated} yêu cầu mới${result.statementQueued ? ", đã xếp email sao kê." : "."}` });
          periods.reload();
        }}>
        <p>Chốt kỳ sao kê cho nhóm <strong>{groups.find((g) => g.id === groupId)?.name}</strong> ngay bây giờ: tạo yêu cầu thanh toán và gửi email sao kê cho thành viên. Mỗi nhóm chỉ tất toán được một lần mỗi ngày.</p>
        <p>Nên bấm “Xem trước cấn trừ” trước để kiểm tra kết quả.</p>
      </ReasonDialog>}
    </AdminPage>
  );
}
