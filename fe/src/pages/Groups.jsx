import React, { useEffect, useMemo, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { Plus, Search, UserPlus, FileText } from "lucide-react";
import { useAppData } from "../context/AppDataContext";
import { useGroupTransactions, myShareOf } from "../hooks/useGroupTransactions";
import { useMediaQuery } from "../hooks/useMediaQuery";
import { PageBody, PageHeader } from "../components/layout/AppShell";
import BillSheet, { BillDetailBody } from "../components/BillDetail";
import { formatMoney, formatRelativeDay, initialOf } from "../utils/formatters";

const PAGE = 20;

const days = (g) => {
  const d = Array.isArray(g.summaryDayOfMonth) ? g.summaryDayOfMonth : g.summaryDayOfMonth ? [g.summaryDayOfMonth] : [];
  return d.length ? `chốt ngày ${d.join(", ")}` : "";
};

function balanceText(value) {
  if (!value) return { text: "Hòa", tone: "zero" };
  return value > 0 ? { text: `+${formatMoney(value)}`, tone: "in" } : { text: `−${formatMoney(-value)}`, tone: "out" };
}

function GroupCard({ group, selected, onSelect }) {
  const bal = balanceText(group.myBalance);
  const balClass = selected
    ? { in: "text-lime", out: "text-coral", zero: "text-[#A9AEB8]" }[bal.tone]
    : { in: "text-incoming", out: "text-debt", zero: "text-muted" }[bal.tone];
  return (
    <button
      type="button"
      onClick={onSelect}
      aria-pressed={selected}
      className={`text-left rounded-[20px] p-4 flex flex-col gap-3 min-h-[112px] cursor-pointer transition-colors ${
        selected ? "bg-ink text-white" : "bg-white text-ink border border-[#E2E4E9] hover:border-[#A9AEB8]"
      }`}
    >
      <span className="flex flex-col gap-0.5 min-w-0">
        <span className="font-bold text-[16px] truncate">{group.name}</span>
        <span className={`text-[13px] truncate ${selected ? "text-[#A9AEB8]" : "text-muted"}`}>
          {group.memberCount ?? group.members?.length ?? 0} người{days(group) ? ` · ${days(group)}` : ""}
        </span>
      </span>
      <span className="mt-auto flex items-baseline justify-between gap-2">
        <span className={`text-xs ${selected ? "text-[#A9AEB8]" : "text-muted"}`}>Số dư của bạn</span>
        <span className={`num font-bold ${balClass}`}>{bal.text}</span>
      </span>
    </button>
  );
}

function BillRow({ tx, userId, selected, onOpen }) {
  const share = myShareOf(tx, userId);
  return (
    <li className="border-t border-line">
      <button
        type="button"
        onClick={onOpen}
        aria-pressed={selected}
        className={`w-full flex items-center gap-3 px-5 py-3.5 text-left cursor-pointer ${selected ? "bg-canvas" : "bg-transparent hover:bg-canvas"}`}
      >
        <span className={`w-10 h-10 rounded-full font-bold flex items-center justify-center shrink-0 ${tx.isPayer ? "bg-ink text-lime" : "bg-[#F0F1F4] text-ink"}`}>
          {initialOf(tx.payerName)}
        </span>
        <span className="flex-1 min-w-0">
          <span className="block font-semibold truncate">{tx.title}</span>
          <span className="block text-[13px] text-muted truncate">{tx.payerName} trả · {formatRelativeDay(tx.createdAt)}</span>
        </span>
        <span className="flex flex-col items-end">
          <span className="num font-bold">{share ? formatMoney(share) : "—"}</span>
          <span className="num text-xs text-muted">trên {formatMoney(tx.totalAmount)}</span>
        </span>
      </button>
    </li>
  );
}

export default function Groups() {
  const { groupId } = useParams();
  const navigate = useNavigate();
  const {
    user, loaded, groups, transactionRevision, openAddBill, openCreateGroup, openAddMember, settleEarly, settlingGroupId,
  } = useAppData();
  const isDesktop = useMediaQuery("(min-width: 1024px)");

  const group = groups.find((g) => g.id === groupId) || (!groupId ? groups[0] : null);
  const ids = useMemo(() => (group ? [group.id] : []), [group]);
  const { transactions, loading, error, retry } = useGroupTransactions(ids, { userId: user?.id, revision: transactionRevision });

  const [tab, setTab] = useState("bills");
  const [query, setQuery] = useState("");
  const [shown, setShown] = useState(PAGE);
  const [selectedTxId, setSelectedTxId] = useState(null);
  const [sheetTx, setSheetTx] = useState(null);

  useEffect(() => {
    setTab("bills");
    setQuery("");
    setShown(PAGE);
    setSelectedTxId(null);
  }, [group?.id]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? transactions.filter((tx) => `${tx.title} ${tx.payerName}`.toLowerCase().includes(q)) : transactions;
  }, [transactions, query]);
  const selectedTx = transactions.find((tx) => tx.id === selectedTxId) || null;
  const totalSpent = transactions.reduce((sum, tx) => sum + (tx.totalAmount || 0), 0);
  const isCreator = group && group.createdById === user?.id;
  const canAddMember = group && (isCreator || user?.role === "ADMIN");

  const openBill = (tx) => {
    setSelectedTxId(tx.id);
    if (!isDesktop) setSheetTx(tx);
  };

  return (
    <PageBody>
      <PageHeader
        title="Nhóm"
        subtitle={groups.length ? `${groups.length} nhóm bạn đang tham gia` : undefined}
        actions={
          <button type="button" onClick={openCreateGroup} className="h-11 px-4 rounded-xl bg-white border border-[#D7DAE0] font-semibold text-sm flex items-center gap-2 cursor-pointer">
            <Plus className="w-4 h-4" /> Tạo nhóm
          </button>
        }
      />

      {loaded && groups.length === 0 && (
        <div className="bg-white rounded-[20px] p-8 text-center">
          <p className="m-0 font-semibold">Bạn chưa ở nhóm nào</p>
          <p className="m-0 mt-1 text-sm text-muted">Tạo một nhóm rồi thêm mọi người bằng email.</p>
          <button type="button" onClick={openCreateGroup} className="mt-4 h-11 px-5 rounded-xl bg-ink text-lime font-bold cursor-pointer">Tạo nhóm đầu tiên</button>
        </div>
      )}

      {groups.length > 0 && (
        <div className="grid gap-3 grid-cols-[repeat(auto-fill,minmax(220px,1fr))]">
          {groups.map((g) => (
            <GroupCard key={g.id} group={g} selected={g.id === group?.id} onSelect={() => navigate(`/groups/${g.id}`)} />
          ))}
        </div>
      )}

      {groupId && loaded && !group && (
        <p role="alert" className="mt-5 text-sm text-debt">Không tìm thấy nhóm này hoặc bạn không còn trong nhóm.</p>
      )}

      {group && (
        <div className="mt-5 grid gap-4 lg:grid-cols-[minmax(0,1fr)_340px] items-start">
          <section aria-label={`Nhóm ${group.name}`} className="bg-white rounded-[20px] overflow-hidden min-w-0">
            <div className="px-5 pt-5 pb-4 flex flex-wrap items-start justify-between gap-4">
              <div className="min-w-0">
                <h2 className="m-0 text-[22px] font-extrabold tracking-tight truncate">{group.name}</h2>
                <p className="m-0 mt-1 text-sm text-muted">{days(group) ? `Mỗi tháng ${days(group)}` : "Chưa đặt ngày chốt sổ"}</p>
              </div>
              <dl className="m-0 flex gap-6">
                <div>
                  <dt className="text-xs text-muted">Phần của bạn</dt>
                  <dd className={`m-0 num font-bold text-lg ${group.myBalance > 0 ? "text-incoming" : group.myBalance < 0 ? "text-debt" : ""}`}>
                    {balanceText(group.myBalance).text}
                  </dd>
                </div>
                <div>
                  <dt className="text-xs text-muted">Cả nhóm đã chi</dt>
                  <dd className="m-0 num font-bold text-lg">{formatMoney(totalSpent)}</dd>
                </div>
              </dl>
            </div>
            <div className="px-5 pb-4 flex flex-wrap gap-2">
              <button type="button" onClick={() => openAddBill(group.id)} className="h-10 px-4 rounded-xl bg-ink text-lime font-bold text-sm flex items-center gap-1.5 cursor-pointer">
                <Plus className="w-4 h-4" strokeWidth={2.6} /> Thêm hóa đơn
              </button>
              <Link to={`/groups/${group.id}/statements`} className="h-10 px-4 rounded-xl bg-[#F0F1F4] text-ink font-semibold text-sm flex items-center gap-1.5 no-underline">
                <FileText className="w-4 h-4" /> Sao kê
              </Link>
              {canAddMember && (
                <button type="button" onClick={() => openAddMember(group)} className="h-10 px-4 rounded-xl bg-[#F0F1F4] text-ink font-semibold text-sm flex items-center gap-1.5 cursor-pointer">
                  <UserPlus className="w-4 h-4" /> Thêm thành viên
                </button>
              )}
              {isCreator && (
                <button
                  type="button"
                  disabled={settlingGroupId === group.id}
                  onClick={() => settleEarly(group)}
                  className="h-10 px-4 rounded-xl bg-[#F0F1F4] text-ink font-semibold text-sm cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                >
                  {settlingGroupId === group.id ? "Đang chốt sổ..." : "Chốt sổ sớm"}
                </button>
              )}
            </div>

            <div role="tablist" aria-label="Nội dung nhóm" className="px-5 flex gap-6 border-b border-line">
              {[["bills", `Hóa đơn (${transactions.length})`], ["members", `Thành viên (${group.members?.length ?? group.memberCount ?? 0})`]].map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  role="tab"
                  aria-selected={tab === key}
                  onClick={() => setTab(key)}
                  className={`h-11 -mb-px border-b-2 text-[15px] font-semibold cursor-pointer bg-transparent ${tab === key ? "border-ink text-ink" : "border-transparent text-muted"}`}
                >
                  {label}
                </button>
              ))}
            </div>

            {tab === "bills" && (
              <div>
                <label className="mx-5 my-3 flex items-center gap-2 h-11 px-3 rounded-xl bg-canvas">
                  <Search className="w-4 h-4 text-muted" aria-hidden="true" />
                  <input
                    type="search"
                    value={query}
                    onChange={(e) => { setQuery(e.target.value); setShown(PAGE); }}
                    placeholder="Tìm hóa đơn hoặc người trả"
                    aria-label="Tìm hóa đơn"
                    className="flex-1 min-w-0 bg-transparent outline-none text-base"
                  />
                </label>
                {loading && <p role="status" className="m-0 px-5 pb-4 text-sm text-muted">Đang tải hóa đơn...</p>}
                {error && (
                  <p role="alert" className="m-0 px-5 pb-4 text-sm text-debt">
                    {error} <button type="button" onClick={retry} className="underline cursor-pointer">Thử lại</button>
                  </p>
                )}
                {!loading && !error && filtered.length === 0 && (
                  <p className="m-0 px-5 pb-5 text-sm text-muted">{query ? "Không có hóa đơn khớp." : "Nhóm chưa có hóa đơn nào."}</p>
                )}
                <ul data-testid="group-bills" className="list-none m-0 p-0">
                  {filtered.slice(0, shown).map((tx) => (
                    <BillRow key={tx.id} tx={tx} userId={user?.id} selected={isDesktop && tx.id === selectedTxId} onOpen={() => openBill(tx)} />
                  ))}
                </ul>
                {filtered.length > shown && (
                  <button type="button" onClick={() => setShown((n) => n + PAGE)} className="w-full h-12 border-t border-line font-semibold text-sm bg-transparent cursor-pointer">
                    Xem thêm {Math.min(PAGE, filtered.length - shown)} hóa đơn
                  </button>
                )}
              </div>
            )}

            {tab === "members" && (
              <ul className="list-none m-0 p-0">
                {(group.members || []).map((m) => {
                  const bal = balanceText(m.balance ?? 0);
                  const isMe = m.userId === user?.id;
                  return (
                    <li key={m.id || m.userId || m.email} className="flex items-center gap-3 px-5 py-3.5 border-t border-line first:border-t-0">
                      <span className="w-10 h-10 rounded-full bg-[#F0F1F4] font-bold flex items-center justify-center shrink-0">{initialOf(m.fullName || m.email)}</span>
                      <span className="flex-1 min-w-0">
                        <span className="block font-semibold truncate">{m.fullName || m.email}{isMe ? " (bạn)" : ""}</span>
                        <span className="block text-[13px] text-muted truncate">{m.email}</span>
                      </span>
                      <span className={`num font-bold ${{ in: "text-incoming", out: "text-debt", zero: "text-muted" }[bal.tone]}`}>{bal.text}</span>
                    </li>
                  );
                })}
                {!group.members?.length && <li className="px-5 py-4 text-sm text-muted">Chưa có danh sách thành viên.</li>}
              </ul>
            )}
          </section>

          <aside aria-label="Chi tiết hóa đơn" className="hidden lg:block bg-white rounded-[20px] p-5 sticky top-6">
            {selectedTx ? (
              <>
                <h2 className="m-0 mb-3 text-lg font-bold">{selectedTx.title}</h2>
                <BillDetailBody tx={selectedTx} groupName={group.name} />
              </>
            ) : (
              <p className="m-0 text-sm text-muted">Chọn một hóa đơn để xem ai trả và mỗi người chịu bao nhiêu.</p>
            )}
          </aside>
        </div>
      )}

      <BillSheet tx={sheetTx} groupName={group?.name} onClose={() => setSheetTx(null)} />
    </PageBody>
  );
}
