import React, { useState } from "react";
import { Link } from "react-router-dom";
import { ChevronRight, Copy, Check, LogOut, QrCode, ShieldCheck, BookOpen } from "lucide-react";
import { useAuth } from "../context/AuthContext";
import { useAppData } from "../context/AppDataContext";
import { PageBody, PageHeader } from "../components/layout/AppShell";
import { initialOf } from "../utils/formatters";

function Row({ icon: Icon, title, hint, onClick, to, href, danger }) {
  const inner = (
    <>
      <Icon aria-hidden="true" className={`w-5 h-5 shrink-0 ${danger ? "text-debt" : "text-muted"}`} />
      <span className="flex-1 min-w-0">
        <span className={`block font-semibold ${danger ? "text-debt" : "text-ink"}`}>{title}</span>
        {hint && <span className="block text-[13px] text-muted">{hint}</span>}
      </span>
      {!danger && <ChevronRight aria-hidden="true" className="w-5 h-5 text-[#A9AEB8]" />}
    </>
  );
  const cls = "w-full min-h-14 flex items-center gap-3 px-5 py-3 text-left bg-transparent no-underline border-t border-line first:border-t-0 cursor-pointer hover:bg-canvas";
  if (to) return <Link to={to} className={cls}>{inner}</Link>;
  if (href) return <a href={href} target="_blank" rel="noopener noreferrer" className={cls}>{inner}</a>;
  return <button type="button" onClick={onClick} className={cls}>{inner}</button>;
}

export default function Account() {
  const { logout } = useAuth();
  const { user, paymentInfo, openPaymentInfo, previewPersonalQr } = useAppData();
  const [copied, setCopied] = useState(false);
  const name = user?.fullName || user?.name || "Bạn";
  const autoConfirm = paymentInfo?.hasSepayApiKey || !!paymentInfo?.sepayApiKey;

  const copy = () => {
    navigator.clipboard?.writeText(paymentInfo.accountNumber);
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  return (
    <PageBody className="max-w-[880px]">
      <PageHeader title="Tài khoản" />

      <section aria-label="Hồ sơ" className="bg-white rounded-[20px] p-5 flex items-center gap-4">
        <span className="w-14 h-14 rounded-full bg-ink text-lime text-xl font-bold flex items-center justify-center shrink-0">{initialOf(name)}</span>
        <span className="min-w-0">
          <span className="block text-lg font-bold truncate">{name}</span>
          <span className="block text-sm text-muted truncate">{user?.email}</span>
        </span>
        {user?.role === "ADMIN" && <span className="ml-auto text-xs font-bold px-2.5 py-1 rounded-full bg-[#EDE7FE] text-[#5B21B6]">Quản trị</span>}
      </section>

      <h2 className="mt-6 mb-2 text-sm font-semibold text-[#555A66]">Tài khoản nhận tiền</h2>
      {paymentInfo?.accountNumber ? (
        <section aria-label="Tài khoản nhận tiền" className="bg-ink text-white rounded-[20px] p-5">
          <div className="flex items-center justify-between gap-3 text-sm text-[#A9AEB8]">
            <span className="font-semibold">{paymentInfo.bankName || paymentInfo.bankCode}</span>
            <span className={`text-xs font-semibold px-2.5 py-1 rounded-full ${autoConfirm ? "bg-lime text-ink" : "bg-ink-2 text-[#A9AEB8]"}`}>
              {autoConfirm ? "Tự xác nhận qua SePay" : "Xác nhận thủ công"}
            </span>
          </div>
          <div className="mt-3 flex items-center gap-2">
            <span className="num text-[22px] font-bold tracking-wider">{paymentInfo.accountNumber}</span>
            <button type="button" onClick={copy} aria-label="Sao chép số tài khoản" className="w-10 h-10 rounded-full flex items-center justify-center hover:bg-ink-2 cursor-pointer">
              {copied ? <Check className="w-4 h-4 text-lime" /> : <Copy className="w-4 h-4" />}
            </button>
          </div>
          <div className="text-sm text-[#A9AEB8] uppercase">{paymentInfo.accountHolderName}</div>
          <div className="mt-4 flex flex-wrap gap-2">
            <button type="button" onClick={previewPersonalQr} className="h-10 px-4 rounded-xl bg-lime text-ink font-bold text-sm flex items-center gap-1.5 cursor-pointer">
              <QrCode className="w-4 h-4" /> Xem mã QR
            </button>
            <button type="button" onClick={openPaymentInfo} className="h-10 px-4 rounded-xl bg-ink-2 text-white font-semibold text-sm cursor-pointer">Sửa</button>
          </div>
        </section>
      ) : (
        <section className="bg-white rounded-[20px] p-5">
          <p className="m-0 font-semibold">Chưa có tài khoản nhận tiền</p>
          <p className="m-0 mt-1 text-sm text-muted">Thêm để mọi người quét mã QR chuyển đúng số tiền cho bạn.</p>
          <button type="button" onClick={openPaymentInfo} className="mt-4 h-11 px-5 rounded-xl bg-ink text-lime font-bold cursor-pointer">Thêm tài khoản</button>
        </section>
      )}

      <h2 className="mt-6 mb-2 text-sm font-semibold text-[#555A66]">Khác</h2>
      <section className="bg-white rounded-[20px] overflow-hidden">
        <Row icon={BookOpen} title="Cách bật tự xác nhận qua SePay" hint="Tiền vào là khoản chuyển tự đánh dấu đã nhận" href="/guides/sepay-setup" />
        {user?.role === "ADMIN" && <Row icon={ShieldCheck} title="Trang quản trị" to="/admin/reconciliation" />}
        <Row icon={LogOut} title="Đăng xuất" onClick={logout} danger />
      </section>
    </PageBody>
  );
}
