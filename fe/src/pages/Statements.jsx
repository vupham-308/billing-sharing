import React from "react";
import { Navigate } from "react-router-dom";
import { useAppData } from "../context/AppDataContext";
import { PageBody, PageHeader } from "../components/layout/AppShell";

/** Mục "Sao kê" trên thanh điều hướng: mở sao kê của nhóm đầu tiên. */
export default function Statements() {
  const { loaded, groups, openCreateGroup } = useAppData();
  if (groups.length) return <Navigate to={`/groups/${groups[0].id}/statements`} replace />;
  return (
    <PageBody>
      <PageHeader title="Sao kê" />
      {loaded ? (
        <div className="bg-white rounded-[20px] p-8 text-center">
          <p className="m-0 font-semibold">Chưa có sao kê nào</p>
          <p className="m-0 mt-1 text-sm text-muted">Sao kê được tạo khi nhóm chốt sổ.</p>
          <button type="button" onClick={openCreateGroup} className="mt-4 h-11 px-5 rounded-xl bg-ink text-lime font-bold cursor-pointer">Tạo nhóm</button>
        </div>
      ) : (
        <p role="status" className="text-sm text-muted">Đang tải...</p>
      )}
    </PageBody>
  );
}
