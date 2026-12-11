import React from "react";
import { NavLink, Outlet, Link } from "react-router-dom";
import { Home, Users, FileText, UserRound, Plus, ShieldCheck } from "lucide-react";
import { useAuth } from "../../context/AuthContext";
import { AppDataProvider, useAppData } from "../../context/AppDataContext";
import AuthCard from "../auth/AuthCard";
import { initialOf } from "../../utils/formatters";

const NAV = [
  { to: "/", label: "Tổng quan", icon: Home, end: true },
  { to: "/groups", label: "Nhóm", icon: Users },
  { to: "/statements", label: "Sao kê", icon: FileText },
  { to: "/account", label: "Tài khoản", icon: UserRound },
];

function Brand() {
  return (
    <Link to="/" className="flex items-center gap-2.5 text-white no-underline">
      <span aria-hidden="true" className="w-9 h-9 rounded-xl bg-lime text-ink flex items-center justify-center font-black text-lg">B</span>
      <span className="font-bold text-[17px] tracking-tight">Billing Sharing</span>
    </Link>
  );
}

function Sidebar() {
  const { user, openDebts, openAddBill } = useAppData();
  const name = user?.fullName || user?.name || "Bạn";
  return (
    <aside className="hidden lg:flex fixed inset-y-0 left-0 w-[248px] bg-ink text-white flex-col px-4 py-6 z-30">
      <div className="px-2"><Brand /></div>
      <button
        type="button"
        onClick={() => openAddBill()}
        className="mt-7 h-12 rounded-xl bg-lime text-ink font-bold text-[15px] flex items-center justify-center gap-2 hover:brightness-95 cursor-pointer"
      >
        <Plus className="w-5 h-5" strokeWidth={2.6} />
        Thêm hóa đơn
      </button>
      <nav aria-label="Điều hướng chính" className="mt-6 flex flex-col gap-1">
        {NAV.map(({ to, label, icon: Icon, end }) => (
          <NavLink
            key={to}
            to={to}
            end={end}
            className={({ isActive }) =>
              `h-11 px-3 rounded-xl flex items-center gap-3 text-[15px] font-semibold no-underline transition-colors ${
                isActive ? "bg-ink-2 text-white" : "text-[#A9AEB8] hover:text-white hover:bg-ink-2/60"
              }`
            }
          >
            {({ isActive }) => (
              <>
                <Icon className={`w-5 h-5 ${isActive ? "text-lime" : ""}`} />
                <span className="flex-1">{label}</span>
                {to === "/" && openDebts.length > 0 && (
                  <span className="min-w-6 h-6 px-1.5 rounded-full bg-coral text-ink text-xs font-bold flex items-center justify-center">
                    {openDebts.length}
                  </span>
                )}
              </>
            )}
          </NavLink>
        ))}
        {user?.role === "ADMIN" && (
          <Link to="/admin/reconciliation" className="h-11 px-3 rounded-xl flex items-center gap-3 text-[15px] font-semibold text-[#A9AEB8] hover:text-white no-underline">
            <ShieldCheck className="w-5 h-5" />
            Trang quản trị
          </Link>
        )}
      </nav>
      <Link to="/account" className="mt-auto flex items-center gap-3 p-3 rounded-2xl bg-ink-2 no-underline text-white">
        <span className="w-10 h-10 rounded-full bg-lime text-ink font-bold flex items-center justify-center shrink-0">{initialOf(name)}</span>
        <span className="min-w-0 flex flex-col">
          <span className="font-semibold text-sm truncate">{name}</span>
          <span className="text-xs text-[#A9AEB8] truncate">{user?.email}</span>
        </span>
      </Link>
    </aside>
  );
}

function MobileTabBar() {
  const { openDebts, openAddBill } = useAppData();
  const tab = ({ to, label, icon: Icon, end }) => (
    <NavLink
      key={to}
      to={to}
      end={end}
      className={({ isActive }) =>
        `relative flex-1 min-w-0 flex flex-col items-center justify-center gap-1 h-14 text-[11px] font-semibold no-underline ${
          isActive ? "text-lime" : "text-[#A9AEB8]"
        }`
      }
    >
      <Icon className="w-[22px] h-[22px]" />
      {label}
      {to === "/" && openDebts.length > 0 && (
        <span className="absolute top-1.5 left-1/2 ml-2 w-2.5 h-2.5 rounded-full bg-coral" aria-label={`${openDebts.length} khoản cần trả`} />
      )}
    </NavLink>
  );
  return (
    <nav
      aria-label="Điều hướng chính"
      className="lg:hidden fixed inset-x-0 bottom-0 z-40 bg-ink pb-[env(safe-area-inset-bottom)]"
    >
      <div className="flex items-center px-2">
        {NAV.slice(0, 2).map(tab)}
        <div className="flex-1 flex justify-center">
          <button
            type="button"
            onClick={() => openAddBill()}
            aria-label="Thêm hóa đơn"
            className="w-14 h-14 -mt-6 rounded-2xl bg-lime text-ink flex items-center justify-center shadow-lg ring-4 ring-canvas cursor-pointer"
          >
            <Plus className="w-7 h-7" strokeWidth={2.6} />
          </button>
        </div>
        {NAV.slice(2).map(tab)}
      </div>
    </nav>
  );
}

function ShellFrame() {
  return (
    <div className="min-h-dvh bg-canvas">
      <Sidebar />
      <main className="lg:pl-[248px] pb-[calc(96px+env(safe-area-inset-bottom))] lg:pb-10">
        <Outlet />
      </main>
      <MobileTabBar />
    </div>
  );
}

/** Khung chung của các trang người dùng: sidebar trên desktop, thanh tab dưới đáy trên mobile. */
export default function AppShell() {
  const { user, isLoading } = useAuth();

  if (isLoading) {
    return (
      <div className="min-h-dvh bg-canvas flex items-center justify-center">
        <div role="status" className="flex flex-col items-center gap-3 text-sm text-muted">
          <span className="w-9 h-9 border-4 border-ink border-t-transparent rounded-full animate-spin" />
          Đang kiểm tra phiên đăng nhập...
        </div>
      </div>
    );
  }

  if (!user) {
    return (
      <div className="min-h-dvh bg-ink flex flex-col">
        <header className="px-5 py-5"><Brand /></header>
        <main className="flex-1 flex items-center justify-center p-4 pb-[calc(2.5rem+env(safe-area-inset-bottom))]">
          <AuthCard initialMode="LOGIN" />
        </main>
      </div>
    );
  }

  return (
    <AppDataProvider>
      <ShellFrame />
    </AppDataProvider>
  );
}

/** Tiêu đề trang dùng chung: tiêu đề lớn + phần phụ + nút bên phải. */
export function PageHeader({ title, subtitle, actions }) {
  return (
    <div className="flex flex-wrap items-end justify-between gap-3 mb-5">
      <div className="min-w-0">
        <h1 className="m-0 text-[26px] lg:text-[30px] font-extrabold tracking-tight text-ink">{title}</h1>
        {subtitle && <p className="m-0 mt-1 text-sm text-muted">{subtitle}</p>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </div>
  );
}

export function PageBody({ children, className = "" }) {
  return <div className={`max-w-[1200px] mx-auto px-4 pt-5 lg:px-10 lg:pt-9 ${className}`}>{children}</div>;
}
