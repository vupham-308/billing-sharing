import React from "react";
import GroupEmailSettings from "./GroupEmailSettings";
import { Users, Calendar, Plus, FolderKanban, CheckCircle2, FileText, Settings2 } from "lucide-react";
import { Link } from "react-router-dom";
import { formatVND } from "../utils/formatters";

export default function GroupList({
  groups = [],
  selectedGroupId,
  onSelectGroup,
  onOpenCreateGroup,
  onOpenCreateModal,
  currentUser,
  onAddMember,
  onDeleteGroup,
  onSettleEarly,
  onEditSettlement,
  settlingGroupId,
}) {
  const handleOpenCreate = onOpenCreateGroup || onOpenCreateModal;

  return (
    <section className="bg-white border border-slate-200/80 rounded-2xl p-4 sm:p-6 shadow-xs">
      <div className="flex items-center justify-between gap-2 mb-4 sm:mb-5">
        <div className="flex items-center gap-2 min-w-0">
          <div className="w-8 h-8 rounded-lg bg-indigo-50 text-indigo-600 flex items-center justify-center shrink-0">
            <Users className="w-4 h-4" />
          </div>
          <div className="min-w-0">
            <h2 className="text-base sm:text-lg font-bold text-slate-900 tracking-tight truncate">Nhóm chi tiêu của bạn</h2>
            <p className="text-xs text-slate-500">Bấm vào nhóm để xem sao kê hóa đơn chi tiết</p>
          </div>
        </div>
        <button
          type="button"
          onClick={handleOpenCreate}
          className="shrink-0 inline-flex items-center gap-1.5 text-xs font-semibold text-indigo-600 hover:text-indigo-700 bg-indigo-50/70 hover:bg-indigo-100/70 px-3 py-2 rounded-lg transition-colors cursor-pointer"
        >
          <Plus className="w-3.5 h-3.5" />
          <span>Tạo nhóm</span>
        </button>
      </div>

      {/* Group Pills / Filter buttons */}
      <div className="flex items-center gap-2 pb-3 overflow-x-auto no-scrollbar border-b border-slate-100 mb-4">
        <button
          onClick={() => onSelectGroup(null)}
          className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors shrink-0 ${
            selectedGroupId === null
              ? "bg-slate-900 text-white"
              : "bg-slate-100 text-slate-600 hover:bg-slate-200 hover:text-slate-900"
          }`}
        >
          Tất cả các nhóm ({groups.length})
        </button>
        {groups.map((group) => (
          <button
            key={group.id}
            onClick={() => onSelectGroup(group.id)}
            className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors shrink-0 ${
              selectedGroupId === group.id
                ? "bg-indigo-600 text-white"
                : "bg-slate-100 text-slate-600 hover:bg-slate-200 hover:text-slate-900"
            }`}
          >
            {group.name}
          </button>
        ))}
      </div>

      {/* Grid of group cards: full width across the layout */}
      <div className="grid grid-cols-1 gap-4">
        {groups.map((group) => {
          const isSelected = selectedGroupId === group.id;

          return (
            <div
              key={group.id}
              onClick={() => onSelectGroup(isSelected ? null : group.id)}
              className={`cursor-pointer group relative p-4 sm:p-5 rounded-2xl border transition-all ${
                isSelected
                  ? "bg-indigo-50/40 border-indigo-500 ring-2 ring-indigo-500/20 shadow-sm"
                  : "bg-white border-slate-200 hover:border-slate-300 hover:shadow-xs"
              }`}
            >
              <div className="flex items-start justify-between gap-3 mb-2">
                <h3 className="font-bold text-slate-900 text-sm sm:text-base group-hover:text-indigo-600 transition-colors">
                  {group.name}
                </h3>
                {group.autoSettleMonthly === false ? (
                  <span
                    title="Chỉ tất toán khi trưởng nhóm bấm nút Tất toán"
                    className="shrink-0 inline-flex items-center gap-1 text-[11px] font-semibold px-2 py-0.5 rounded-lg bg-amber-50 text-amber-700 border border-amber-200/80"
                  >
                    <Calendar className="w-3 h-3 text-amber-600" />
                    <span>Tất toán thủ công</span>
                  </span>
                ) : group.summaryDayOfMonth && group.summaryDayOfMonth.length > 0 ? (
                  <span
                    title={`Chốt sao kê và gửi mail vào ngày ${Array.isArray(group.summaryDayOfMonth) ? group.summaryDayOfMonth.join(", ") : group.summaryDayOfMonth} hàng tháng`}
                    className="shrink-0 inline-flex items-center gap-1 text-[11px] font-semibold px-2 py-0.5 rounded-lg bg-slate-100 text-slate-600 border border-slate-200/80"
                  >
                    <Calendar className="w-3 h-3 text-slate-500" />
                    <span>Ngày {Array.isArray(group.summaryDayOfMonth) ? group.summaryDayOfMonth.join(", ") : group.summaryDayOfMonth}</span>
                  </span>
                ) : null}
              </div>

              {group.description && (
                <p className="text-xs text-slate-500 mb-3">{group.description}</p>
              )}

              <div className="pt-3 border-t border-slate-100 text-xs space-y-2">
                <div className="flex items-center justify-between text-slate-600 font-medium">
                  <div className="flex items-center gap-1.5">
                    <Users className="w-3.5 h-3.5 text-slate-400" />
                    <span>{group.memberCount ?? group.members?.length ?? "—"} thành viên</span>
                  </div>
                  {group.members && group.members.length > 0 && (
                    <span className="text-[11px] text-slate-400 font-normal">Số dư trong nhóm</span>
                  )}
                </div>

                {group.members && group.members.length > 0 && (
                  <div className="space-y-1.5 pt-0.5">
                    {group.members.map((m) => {
                      const bal = m.balance ?? 0;
                      const isPos = bal > 0;
                      const isZero = bal === 0;
                      const isMe = currentUser && (m.userId === currentUser.id || m.email === currentUser.email);

                      return (
                        <div
                          key={m.id || m.userId || m.email}
                          className="flex items-center justify-between text-xs py-1.5 px-3 rounded-lg bg-slate-50/80 border border-slate-200/60"
                        >
                          <div className="flex items-center gap-1.5 min-w-0">
                            <span className="font-semibold text-slate-800 truncate">
                              {m.fullName || m.email}
                            </span>
                            {isMe && (
                              <span className="text-[10px] font-bold px-1.5 py-0.5 rounded bg-indigo-50 text-indigo-700 border border-indigo-100 shrink-0">
                                Bạn
                              </span>
                            )}
                          </div>
                          <span
                            className={`font-bold shrink-0 ml-2 ${
                              isZero
                                ? "text-slate-500"
                                : isPos
                                ? "text-emerald-600"
                                : "text-rose-600"
                            }`}
                          >
                            {isPos ? "+" : ""}
                            {formatVND(bal)}
                          </span>
                        </div>
                      );
                    })}
                  </div>
                )}
              </div>

              {group.createdById === currentUser?.id && <GroupEmailSettings group={group} />}

              <div className="mt-3.5 pt-3 border-t border-slate-100/80 flex flex-wrap items-center justify-between gap-2">
                <Link
                  to={`/groups/${group.id}/statements`}
                  onClick={(event) => event.stopPropagation()}
                  className="inline-flex items-center gap-1.5 text-xs font-semibold text-slate-700 hover:text-indigo-600 bg-slate-50 hover:bg-indigo-50 border border-slate-200/80 hover:border-indigo-200 px-2.5 py-1.5 rounded-lg transition-colors cursor-pointer"
                >
                  <FileText className="w-3.5 h-3.5 text-slate-500 group-hover:text-indigo-600" />
                  <span>Xem sao kê</span>
                </Link>

                <div className="flex flex-wrap items-center gap-2">
                  {onAddMember && (currentUser?.role === "ADMIN" || group.createdById === currentUser?.id) && (
                    <button
                      type="button"
                      className="inline-flex items-center gap-1 text-xs font-semibold text-indigo-600 hover:text-indigo-700 bg-indigo-50/80 hover:bg-indigo-100 px-2.5 py-1.5 rounded-lg transition-colors cursor-pointer"
                      onClick={(event) => {
                        event.stopPropagation();
                        onAddMember(group);
                      }}
                    >
                      <span>+ Thêm thành viên bằng email</span>
                    </button>
                  )}
                  {onEditSettlement && group.createdById === currentUser?.id && (
                    <button
                      type="button"
                      className="inline-flex items-center gap-1 text-xs font-semibold text-slate-700 hover:text-indigo-700 bg-slate-100 hover:bg-indigo-50 border border-slate-200/80 px-2.5 py-1.5 rounded-lg transition-colors cursor-pointer"
                      onClick={(event) => {
                        event.stopPropagation();
                        onEditSettlement(group);
                      }}
                    >
                      <Settings2 className="w-3.5 h-3.5 text-slate-500" />
                      <span>Cài đặt tất toán</span>
                    </button>
                  )}
                  {onDeleteGroup && group.createdById === currentUser?.id && <button type="button"
                    onClick={(event) => { event.stopPropagation(); onDeleteGroup(group); }}
                    className="text-xs font-semibold text-rose-700 px-2.5 py-1.5 rounded-lg bg-rose-50">Xóa nhóm</button>}
                  {onSettleEarly && group.createdById === currentUser?.id && (
                    <button
                      type="button"
                      disabled={settlingGroupId === group.id}
                      className="inline-flex items-center gap-1 text-xs font-semibold text-emerald-700 hover:text-emerald-800 bg-emerald-50 hover:bg-emerald-100 border border-emerald-200/70 px-2.5 py-1.5 rounded-lg transition-colors disabled:cursor-not-allowed disabled:opacity-50 cursor-pointer"
                      onClick={(event) => {
                        event.stopPropagation();
                        onSettleEarly(group);
                      }}
                    >
                      <CheckCircle2 className="w-3.5 h-3.5 text-emerald-600" />
                      <span>
                        {settlingGroupId === group.id
                          ? "Đang tất toán..."
                          : group.autoSettleMonthly === false
                          ? "Tất toán"
                          : "Tất toán trước hạn"}
                      </span>
                    </button>
                  )}
                </div>
              </div>
            </div>
          );
        })}

        {groups.length === 0 && (
          <div className="col-span-full py-8 text-center text-slate-400 border border-dashed border-slate-200 rounded-xl">
            <FolderKanban className="w-8 h-8 mx-auto mb-2 text-slate-300" />
            <p className="text-sm font-medium">Bạn chưa tham gia nhóm nào</p>
            <button
              type="button"
              onClick={handleOpenCreate}
              className="mt-2 text-xs font-semibold text-indigo-600 hover:text-indigo-700 hover:underline cursor-pointer"
            >
              + Bấm vào đây để tạo nhóm đầu tiên
            </button>
          </div>
        )}
      </div>
    </section>
  );
}
