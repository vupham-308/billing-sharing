import React, { useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { adminUserApi } from "../services/api";
import { AdminPage, Pager, ReasonDialog, date, money, useLoader } from "../components/admin/AdminCommon";

const th = "p-3 text-left text-xs font-semibold text-slate-500 whitespace-nowrap";
const td = "p-3 align-top";

function UserDetail({ id, onClose, onChanged }) {
  const { data, loading, error, reload } = useLoader(() => adminUserApi.detail(id), [id]);
  const [locking, setLocking] = useState(false);
  const u = data?.user;
  return (
    <section className="bg-white border border-purple-200 rounded-2xl p-5 space-y-4">
      {loading && !data ? <p role="status">Đang tải...</p> : error ? <p role="alert" className="text-rose-700">{error}</p> : data && <>
        <div className="flex flex-wrap justify-between gap-3">
          <div>
            <h2 className="font-bold text-lg">{u.fullName}</h2>
            <p className="text-sm text-slate-500">{u.email} · {u.role === "ADMIN" ? "Quản trị viên" : "Thành viên"} · tạo {date(u.createdAt)}</p>
          </div>
          <div className="flex gap-2 items-start">
            {u.role !== "ADMIN" && <button onClick={() => setLocking(true)} className={`px-3 py-2 rounded-lg text-white text-sm font-semibold ${u.isActive ? "bg-rose-600" : "bg-emerald-600"}`}>{u.isActive ? "Khóa tài khoản" : "Mở khóa"}</button>}
            <button onClick={onClose} className="px-3 py-2 rounded-lg border text-sm">Đóng</button>
          </div>
        </div>
        <div className="grid gap-3 sm:grid-cols-3 text-sm">
          <div><p className="text-xs text-slate-500">Số dư lưu</p><p className="font-semibold">{money(u.storedBalance)}</p></div>
          <div><p className="text-xs text-slate-500">Suy ra từ bill chưa trả</p><p className={`font-semibold ${u.storedBalance !== u.derivedBalance ? "text-rose-700" : ""}`}>{money(u.derivedBalance)}</p></div>
          <div><p className="text-xs text-slate-500">Nhận tiền</p><p>{data.bankName ? `${data.bankName} · ${data.accountNumberMasked} · ${data.accountHolderName || ""}` : "Chưa khai báo tài khoản"}</p>
            <p className="text-xs text-slate-500">{u.hasSepayKey ? "Đã cấu hình SePay" : "Chưa cấu hình SePay"}</p></div>
        </div>
        <div className="overflow-x-auto border rounded-xl">
          <table className="w-full text-sm">
            <thead className="bg-slate-50"><tr>{["Nhóm", "Số dư lưu", "Suy ra từ bill", "Tham gia"].map((h) => <th key={h} className={th}>{h}</th>)}</tr></thead>
            <tbody className="divide-y divide-slate-100">{data.memberships.map((m) => <tr key={m.groupId}>
              <td className={td}>{m.groupName}</td>
              <td className={`${td} whitespace-nowrap`}>{money(m.storedBalance)}</td>
              <td className={`${td} whitespace-nowrap ${m.storedBalance !== m.derivedBalance ? "text-rose-700 font-semibold" : ""}`}>{money(m.derivedBalance)}</td>
              <td className={`${td} whitespace-nowrap`}>{date(m.joinedAt)}</td>
            </tr>)}</tbody>
          </table>
        </div>
        <div className="flex flex-wrap gap-4 text-sm">
          <Link to={`/admin/transactions?userId=${u.id}`} className="text-indigo-700 font-semibold">Hóa đơn liên quan</Link>
          <Link to={`/admin/audit-logs?targetId=${u.id}`} className="text-indigo-700 font-semibold">Nhật ký</Link>
          {u.storedBalance !== u.derivedBalance && <Link to="/admin/reconciliation" className="text-rose-700 font-semibold">Số dư lệch: mở Đối soát</Link>}
        </div>
      </>}
      {locking && <ReasonDialog title={u.isActive ? "Khóa tài khoản" : "Mở khóa tài khoản"} danger={u.isActive}
        confirmLabel={u.isActive ? "Khóa" : "Mở khóa"} onClose={() => setLocking(false)}
        onConfirm={async (reason) => { await adminUserApi.setActive(u.id, !u.isActive, reason); setLocking(false); reload(); onChanged(); }}>
        <p>{u.isActive ? `${u.fullName} sẽ không đăng nhập hoặc dùng phiên hiện tại được nữa. Công nợ và yêu cầu thanh toán giữ nguyên.` : `${u.fullName} sẽ đăng nhập lại được.`}</p>
      </ReasonDialog>}
    </section>
  );
}

export default function AdminUsers() {
  const [params, setParams] = useSearchParams();
  const focus = params.get("focus");
  const [filters, setFilters] = useState({ search: "", active: "" });
  const [draft, setDraft] = useState("");
  const [page, setPage] = useState(0);
  const { data, loading, error, reload } = useLoader(() => {
    const q = { page, size: 20 };
    if (filters.search) q.search = filters.search;
    if (filters.active !== "") q.active = filters.active;
    return adminUserApi.list(q);
  }, [filters, page]);
  const filter = (key, value) => { setPage(0); setFilters((prev) => ({ ...prev, [key]: value })); };
  const open = (id) => setParams(id ? { focus: id } : {});

  return (
    <AdminPage title="Người dùng" description="Số dư lưu so với số dư suy ra từ bill chưa trả, các nhóm tham gia, tài khoản nhận tiền và khóa/mở tài khoản.">
      {focus && <UserDetail id={focus} onClose={() => open(null)} onChanged={reload} />}
      <form onSubmit={(e) => { e.preventDefault(); filter("search", draft.trim()); }} className="bg-white border border-slate-200 rounded-2xl p-4 grid gap-4 sm:grid-cols-2">
        <div><label htmlFor="user-search" className="text-sm text-slate-600">Tìm tên hoặc email</label>
          <div className="flex gap-2 mt-1"><input id="user-search" value={draft} onChange={(e) => setDraft(e.target.value)} className="min-w-0 w-full border border-slate-200 rounded-lg p-2" />
            <button className="px-3 rounded-lg bg-indigo-600 text-white">Tìm</button></div></div>
        <label className="text-sm text-slate-600">Trạng thái
          <select value={filters.active} onChange={(e) => filter("active", e.target.value)} className="block w-full border border-slate-200 rounded-lg p-2 mt-1">
            <option value="">Tất cả</option><option value="true">Đang hoạt động</option><option value="false">Bị khóa / chưa kích hoạt</option>
          </select>
        </label>
      </form>
      {error && <p role="alert" className="text-rose-700">{error}</p>}
      {loading && !data ? <p role="status">Đang tải...</p> : data && <>
        <div className="bg-white border border-slate-200 rounded-2xl overflow-x-auto">
          <table className="w-full text-sm">
            <thead className="bg-slate-50"><tr>{["Người dùng", "Trạng thái", "Số dư lưu", "Suy ra từ bill", "Nhóm", "Nhận tiền", ""].map((h) => <th key={h} className={th}>{h}</th>)}</tr></thead>
            <tbody className="divide-y divide-slate-100">{data.content.map((u) => <tr key={u.id} className={focus === u.id ? "bg-purple-50" : ""}>
              <td className={td}><p className="font-medium">{u.fullName}{u.role === "ADMIN" && <span className="ml-2 text-xs text-purple-700">Admin</span>}</p><p className="text-xs text-slate-500">{u.email}</p></td>
              <td className={td}><span className={u.isActive ? "text-emerald-700" : "text-rose-700"}>{u.isActive ? "Hoạt động" : "Bị khóa"}</span></td>
              <td className={`${td} whitespace-nowrap`}>{money(u.storedBalance)}</td>
              <td className={`${td} whitespace-nowrap ${u.storedBalance !== u.derivedBalance ? "text-rose-700 font-semibold" : ""}`}>{money(u.derivedBalance)}</td>
              <td className={td}>{u.groupCount}</td>
              <td className={`${td} text-xs`}>{u.hasBankInfo ? "Có tài khoản" : "Chưa có"}{u.hasSepayKey ? " · SePay" : ""}</td>
              <td className={td}><button onClick={() => open(u.id)} className="text-indigo-700 font-semibold">Chi tiết</button></td>
            </tr>)}</tbody>
          </table>
        </div>
        <Pager page={page} totalPages={data.totalPages} onChange={setPage} />
      </>}
    </AdminPage>
  );
}
