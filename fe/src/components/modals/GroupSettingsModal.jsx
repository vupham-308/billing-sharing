import React, { useState } from "react";
import { X } from "lucide-react";
import { groupApi } from "../../services/api";
import GroupEmailSettings from "../GroupEmailSettings";
import AddGroupMemberModal from "./AddGroupMemberModal";
import CreateGroupModal from "./CreateGroupModal";

export default function GroupSettingsModal({ group, isLeader, onClose, onChanged, onSaveSettlement }) {
  const [section, setSection] = useState(isLeader ? "name" : "members");
  const [name, setName] = useState(group.name);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [saved, setSaved] = useState(false);
  const sections = isLeader ? [["name", "Tên nhóm"], ["settlement", "Tất toán"], ["email", "Email"], ["members", "Thành viên"]] : [["members", "Thành viên"]];

  async function rename(event) {
    event.preventDefault();
    if (busy || !name.trim() || name.trim() === group.name) return;
    setBusy(true);
    setError("");
    setSaved(false);
    try {
      const updated = await groupApi.rename(group.id, name.trim());
      setName(updated.name);
      onChanged({ name: updated.name });
      setSaved(true);
    } catch (err) {
      setError(err.response?.data?.message || "Không thể đổi tên nhóm.");
    } finally {
      setBusy(false);
    }
  }

  return <div className="fixed inset-0 z-50 flex items-end justify-center bg-slate-900/50 sm:items-center sm:p-4">
    <section role="dialog" aria-modal="true" aria-labelledby="group-settings-title"
      className="max-h-[92dvh] w-full max-w-xl overflow-y-auto rounded-t-2xl bg-white p-4 shadow-xl sm:rounded-2xl sm:p-6">
      <div className="mb-4 flex items-center justify-between gap-3">
        <h2 id="group-settings-title" className="min-w-0 break-words text-lg font-bold text-slate-900">Cài đặt · {group.name}</h2>
        <button type="button" onClick={onClose} aria-label="Đóng cài đặt" className="shrink-0 rounded-lg p-2 hover:bg-slate-100"><X className="h-5 w-5" /></button>
      </div>
      <nav aria-label="Cài đặt nhóm" className="mb-4 flex flex-wrap gap-2 border-b border-slate-100 pb-3">
        {sections.map(([id, label]) => <button key={id} type="button" aria-pressed={section === id}
          onClick={() => setSection(id)} className={`rounded-lg px-3 py-2 text-sm font-semibold ${section === id ? "bg-indigo-50 text-indigo-700" : "text-slate-600 hover:bg-slate-50"}`}>
          {label}
        </button>)}
      </nav>
      {section === "name" && <form onSubmit={rename} className="space-y-3">
        <label htmlFor="group-settings-name" className="block text-sm font-semibold">Tên nhóm</label>
        <input id="group-settings-name" required maxLength={255} value={name} disabled={busy}
          onChange={(event) => { setName(event.target.value); setSaved(false); }}
          className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm" />
        {error && <p role="alert" className="text-sm text-rose-700">{error}</p>}
        {saved && <p role="status" className="text-sm text-emerald-700">Đã đổi tên nhóm.</p>}
        <button type="submit" disabled={busy || !name.trim() || name.trim() === group.name}
          className="rounded-xl bg-indigo-600 px-4 py-2 text-sm font-semibold text-white disabled:opacity-50">{busy ? "Đang lưu..." : "Lưu tên nhóm"}</button>
      </form>}
      {section === "settlement" && <CreateGroupModal isOpen embedded editingGroup={group} onSubmit={onSaveSettlement} />}
      {section === "email" && <GroupEmailSettings group={group} embedded onSaved={onChanged} />}
      {section === "members" && <AddGroupMemberModal group={group} embedded canRemove={isLeader}
        onMembersChanged={(_, members) => onChanged({ members, memberCount: members.length })} />}
    </section>
  </div>;
}
