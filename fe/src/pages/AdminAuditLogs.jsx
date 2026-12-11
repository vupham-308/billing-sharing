import React, { useState } from "react";
import { useSearchParams } from "react-router-dom";
import { adminAuditApi } from "../services/api";
import { AdminPage, Pager, date, useLoader } from "../components/admin/AdminCommon";

const ACTION_LABELS = {
  TRANSACTION_UPDATE: "Sửa hóa đơn",
  TRANSACTION_DELETE: "Xóa hóa đơn",
  SHARES_MARK_PAID: "Đánh dấu bill đã trả",
  INTERIM_DELETE: "Xóa giao dịch tạm",
  BALANCE_RECALCULATE: "Tính lại số dư",
  PAYMENT_REQUEST_COMPLETE: "Hoàn tất yêu cầu thủ công",
  PAYMENT_REQUEST_CANCEL: "Hủy yêu cầu",
  GROUP_SETTLE: "Tất toán nhóm",
  USER_LOCK: "Khóa tài khoản",
  USER_UNLOCK: "Mở khóa tài khoản",
};

function pretty(json) {
  try { return JSON.stringify(JSON.parse(json), null, 2); } catch { return json; }
}

export default function AdminAuditLogs() {
  const [params] = useSearchParams();
  const targetId = params.get("targetId") || "";
  const [action, setAction] = useState("");
  const [page, setPage] = useState(0);
  const { data, loading, error, reload } = useLoader(() => {
    const q = { page, size: 30 };
    if (targetId) q.targetId = targetId; else if (action) q.action = action;
    return adminAuditApi.list(q);
  }, [targetId, action, page]);

  return (
    <AdminPage title="Nhật ký thao tác" description="Mọi thao tác quản trị làm thay đổi tiền, trạng thái thanh toán hoặc tài khoản: ai làm, lúc nào, lý do và dữ liệu trước/sau."
      actions={<button onClick={reload} className="px-4 py-2 rounded-xl bg-purple-100 text-purple-700 font-semibold">Làm mới</button>}>
      <div className="bg-white border border-slate-200 rounded-2xl p-4 flex flex-wrap gap-4 items-end">
        <label className="text-sm text-slate-600 min-w-60">Loại thao tác
          <select value={action} disabled={Boolean(targetId)} onChange={(e) => { setPage(0); setAction(e.target.value); }} className="block w-full border border-slate-200 rounded-lg p-2 mt-1">
            <option value="">Tất cả</option>
            {Object.entries(ACTION_LABELS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </select>
        </label>
        {targetId && <p className="text-sm text-slate-600">Đang lọc theo đối tượng <code className="text-xs">{targetId}</code></p>}
      </div>
      {error && <p role="alert" className="text-rose-700">{error}</p>}
      {loading && !data ? <p role="status">Đang tải...</p> : data && <>
        {data.content.length === 0 ? <p className="bg-white p-6 rounded-2xl border border-slate-200">Chưa có thao tác nào.</p> :
          <ul className="space-y-3">{data.content.map((log) => <li key={log.id} className="bg-white border border-slate-200 rounded-2xl p-4 text-sm">
            <div className="flex flex-wrap justify-between gap-2">
              <p className="font-semibold">{ACTION_LABELS[log.action] || log.action}</p>
              <p className="text-slate-500">{date(log.createdAt)}</p>
            </div>
            <p className="text-slate-600">Bởi {log.actorName || "—"}{log.targetId ? ` · ${log.targetType} ${log.targetId}` : ""}</p>
            {log.reason && <p className="mt-1">Lý do: <span className="text-slate-800">{log.reason}</span></p>}
            {log.detailJson && <details className="mt-2"><summary className="cursor-pointer text-indigo-700">Chi tiết</summary>
              <pre className="mt-2 bg-slate-50 rounded-lg p-3 text-xs overflow-x-auto whitespace-pre-wrap break-words">{pretty(log.detailJson)}</pre></details>}
          </li>)}</ul>}
        <Pager page={page} totalPages={data.totalPages} onChange={setPage} />
      </>}
    </AdminPage>
  );
}
