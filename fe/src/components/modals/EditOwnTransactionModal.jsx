import React, { useEffect, useState } from "react";
import { groupApi, transactionApi } from "../../services/api";
import TransactionFormModal, { TransactionModalFrame } from "./TransactionFormModal";

export default function EditOwnTransactionModal({ transactionId, groups, onClose, onSaved }) {
  const [draft, setDraft] = useState(null);
  const [error, setError] = useState("");
  const [retry, setRetry] = useState(0);

  useEffect(() => {
    let active = true;
    async function load() {
      try {
        const transaction = await transactionApi.getTransaction(transactionId);
        const groupMembers = await groupApi.getMembers(transaction.groupId);
        if (!active) return;

        const existing = (transaction.sharingMembers || []).map((share) => ({ ...share, shareId: share.id }));
        const existingIds = new Set(existing.map((share) => share.userId));
        const availableMembers = groupMembers
          .map((member) => ({ userId: member.userId || member.id, fullName: member.fullName || member.name, shareAmount: 0 }))
          .filter((member) => !existingIds.has(member.userId));
        setDraft({ ...transaction, sharingMembers: [...existing, ...availableMembers] });
      } catch (err) {
        if (active) setError(err.response?.data?.message || "Không thể tải hóa đơn. Vui lòng thử lại.");
      }
    }
    load();
    return () => { active = false; };
  }, [transactionId, retry]);

  if (!draft) {
    return (
      <TransactionModalFrame title="Sửa hóa đơn của bạn" onClose={onClose}>
        <div className="p-4 sm:p-6 text-sm text-slate-600">
          {error ? (
            <div className="space-y-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-rose-700">
              <p role="alert">{error}</p>
              <button type="button" className="font-semibold underline"
                onClick={() => { setError(""); setRetry((value) => value + 1); }}>
                Thử lại
              </button>
            </div>
          ) : <p role="status">Đang tải hóa đơn...</p>}
        </div>
      </TransactionModalFrame>
    );
  }

  return (
    <TransactionFormModal
      isOpen
      editDraft={draft}
      groups={groups}
      currentUserId={draft.payer.id}
      onClose={onClose}
      onSubmit={async (payload) => {
        await transactionApi.update(transactionId, payload);
        onSaved();
      }}
    />
  );
}
