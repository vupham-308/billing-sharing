import React, { useMemo, useState } from "react";
import { Link } from "react-router-dom";
import { ChevronRight } from "lucide-react";
import { useAppData } from "../context/AppDataContext";
import { useGroupTransactions, myShareOf } from "../hooks/useGroupTransactions";
import { PageBody } from "../components/layout/AppShell";
import BillSheet from "../components/BillDetail";
import { formatMoney, formatRelativeDay, initialOf } from "../utils/formatters";

function Avatar({ name, tone = "light" }) {
  const cls = tone === "dark" ? "bg-ink text-lime" : "bg-[#F0F1F4] text-ink";
  return <span className={`w-10 h-10 rounded-full ${cls} font-bold flex items-center justify-center shrink-0`}>{initialOf(name)}</span>;
}

function Section({ title, count, children, action }) {
  return (
    <section className="bg-white rounded-[20px] overflow-hidden">
      <div className="flex items-center justify-between gap-3 px-5 pt-4 pb-2">
        <h2 className="m-0 text-lg font-bold">
          {title}
          {count > 0 && <span className="ml-2 text-sm font-semibold text-muted">{count}</span>}
        </h2>
        {action}
      </div>
      {children}
    </section>
  );
}

function Empty({ children }) {
  return <p className="m-0 px-5 pb-5 pt-1 text-sm text-muted">{children}</p>;
}

function DebtRow({ item, onPay }) {
  const waiting = item.status === "WAITING_APPROVE";
  return (
    <li className="flex items-center gap-3 px-5 py-3.5 border-t border-line">
      <Avatar name={item.toUserName} />
      <Link to={`/payment-requests/${item.id}`} className="flex-1 min-w-0 no-underline text-ink">
        <span className="block font-semibold truncate">Chuyển cho {item.toUserName}</span>
        <span className="block text-[13px] text-muted truncate">{item.groupName || item.periodTitle || item.transactionTitle}</span>
      </Link>
      <span className="flex flex-col items-end gap-1">
        <span className="num font-bold text-debt">{formatMoney(item.amount)}</span>
        {waiting && <span className="text-xs font-semibold text-muted whitespace-nowrap">Chờ xác nhận</span>}
      </span>
      {!waiting && (
        <button
          type="button"
          onClick={() => onPay(item)}
          className="h-10 px-4 rounded-xl bg-ink text-lime font-bold text-sm cursor-pointer shrink-0"
        >
          Trả
        </button>
      )}
    </li>
  );
}

function CreditRow({ item, onApprove, onReject }) {
  const waiting = item.status === "WAITING_APPROVE";
  return (
    <li className="px-5 py-3.5 border-t border-line">
      <div className="flex items-center gap-3">
        <Avatar name={item.fromUserName} />
        <Link to={`/payment-requests/${item.id}`} className="flex-1 min-w-0 no-underline text-ink">
          <span className="block font-semibold truncate">{item.fromUserName} chuyển cho bạn</span>
          <span className="block text-[13px] text-muted truncate">
            {waiting ? "Đã báo chuyển khoản, bạn kiểm tra giúp" : item.groupName || "Chưa chuyển"}
          </span>
        </Link>
        <span className="num font-bold text-incoming">{formatMoney(item.amount)}</span>
      </div>
      {waiting && (
        <div className="mt-3 ml-[52px] grid grid-cols-2 gap-2">
          <button type="button" onClick={() => onApprove(item.id)} className="h-10 rounded-xl bg-ink text-white font-semibold text-sm cursor-pointer">
            Đã nhận
          </button>
          <button type="button" onClick={() => onReject(item.id)} className="h-10 rounded-xl bg-[#F0F1F4] text-ink font-semibold text-sm cursor-pointer">
            Chưa nhận
          </button>
        </div>
      )}
    </li>
  );
}

export default function Home() {
  const {
    user, loaded, groups, openDebts, openCredits, totalYouOwe, totalOwedToYou, paymentInfo,
    openQr, approveCredit, rejectCredit, openPaymentInfo, openAddBill, transactionRevision,
  } = useAppData();
  const groupIds = useMemo(() => groups.map((g) => g.id), [groups]);
  const { transactions, loading, error, retry } = useGroupTransactions(groupIds, {
    userId: user?.id, allPages: false, pageSize: 10, revision: transactionRevision,
  });
  const [openTx, setOpenTx] = useState(null);
  const groupName = (id) => groups.find((g) => g.id === id)?.name;
  const recent = transactions.slice(0, 8);
  const firstName = (user?.fullName || user?.name || "bạn").trim().split(/\s+/).pop();

  return (
    <PageBody>
      <p className="m-0 mb-3 text-[15px] text-muted">Chào {firstName}</p>

      <section aria-label="Số dư của bạn" className="bg-ink text-white rounded-[24px] p-5 lg:p-7 grid grid-cols-2 gap-4">
        <div className="flex flex-col gap-1 min-w-0">
          <span className="text-sm text-[#A9AEB8]">Bạn cần trả</span>
          <span className={`num text-[26px] lg:text-[34px] font-extrabold tracking-tight ${totalYouOwe > 0 ? "text-coral" : "text-white"}`}>
            {formatMoney(totalYouOwe)}
          </span>
          <span className="text-[13px] text-[#A9AEB8]">{openDebts.length ? `${openDebts.length} khoản` : "Không nợ ai"}</span>
        </div>
        <div className="flex flex-col gap-1 min-w-0 pl-4 border-l border-ink-2">
          <span className="text-sm text-[#A9AEB8]">Sắp nhận</span>
          <span className={`num text-[26px] lg:text-[34px] font-extrabold tracking-tight ${totalOwedToYou > 0 ? "text-lime" : "text-white"}`}>
            {formatMoney(totalOwedToYou)}
          </span>
          <span className="text-[13px] text-[#A9AEB8]">{openCredits.length ? `${openCredits.length} khoản` : "Chưa có khoản nào"}</span>
        </div>
      </section>

      {loaded && !paymentInfo && (
        <button
          type="button"
          onClick={openPaymentInfo}
          className="mt-3 w-full flex items-center gap-3 p-4 rounded-2xl bg-white text-left cursor-pointer"
        >
          <span className="flex-1 min-w-0">
            <span className="block font-semibold">Cài tài khoản nhận tiền</span>
            <span className="block text-[13px] text-muted">Để mọi người quét mã QR chuyển cho bạn</span>
          </span>
          <ChevronRight className="w-5 h-5 text-muted" />
        </button>
      )}

      <div className="mt-5 grid gap-4 lg:grid-cols-2 items-start">
        <Section title="Cần trả" count={openDebts.length}>
          {openDebts.length ? (
            <ul className="list-none m-0 p-0">{openDebts.map((d) => <DebtRow key={d.id} item={d} onPay={openQr} />)}</ul>
          ) : (
            <Empty>Bạn không nợ ai.</Empty>
          )}
        </Section>
        <Section title="Sắp nhận" count={openCredits.length}>
          {openCredits.length ? (
            <ul className="list-none m-0 p-0">
              {openCredits.map((c) => <CreditRow key={c.id} item={c} onApprove={approveCredit} onReject={rejectCredit} />)}
            </ul>
          ) : (
            <Empty>Chưa ai cần chuyển cho bạn.</Empty>
          )}
        </Section>
      </div>

      <div className="mt-4">
        <Section title="Hóa đơn gần đây" action={<Link to="/groups" className="text-sm font-semibold text-ink">Xem theo nhóm</Link>}>
          {loading && <Empty>Đang tải hóa đơn...</Empty>}
          {error && (
            <p role="alert" className="m-0 px-5 pb-4 text-sm text-debt">
              {error} <button type="button" onClick={retry} className="underline cursor-pointer">Thử lại</button>
            </p>
          )}
          {!loading && !error && recent.length === 0 && (
            <Empty>
              Chưa có hóa đơn nào.{" "}
              <button type="button" onClick={() => openAddBill()} className="font-semibold underline cursor-pointer">Thêm hóa đơn đầu tiên</button>
            </Empty>
          )}
          <ul className="list-none m-0 p-0">
            {recent.map((tx) => {
              const share = myShareOf(tx, user?.id);
              return (
                <li key={tx.id} className="border-t border-line">
                  <button type="button" onClick={() => setOpenTx(tx)} className="w-full flex items-center gap-3 px-5 py-3.5 text-left bg-transparent hover:bg-canvas cursor-pointer">
                    <Avatar name={tx.payerName} tone={tx.isPayer ? "dark" : "light"} />
                    <span className="flex-1 min-w-0">
                      <span className="block font-semibold truncate">{tx.title}</span>
                      <span className="block text-[13px] text-muted truncate">
                        {tx.payerName} trả · {formatRelativeDay(tx.createdAt)}{groupName(tx.groupId) ? ` · ${groupName(tx.groupId)}` : ""}
                      </span>
                    </span>
                    <span className="flex flex-col items-end">
                      <span className="num font-bold">{share ? formatMoney(share) : "—"}</span>
                      <span className="num text-xs text-muted">trên {formatMoney(tx.totalAmount)}</span>
                    </span>
                  </button>
                </li>
              );
            })}
          </ul>
        </Section>
      </div>

      <BillSheet tx={openTx} groupName={openTx ? groupName(openTx.groupId) : ""} onClose={() => setOpenTx(null)} />
    </PageBody>
  );
}
