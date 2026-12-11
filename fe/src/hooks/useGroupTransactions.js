import { useEffect, useState } from "react";
import { groupApi } from "../services/api";

export function normalizeTransaction(tx, currentUserId) {
  const payerId = tx.payer?.id || tx.payerId;
  const isPayer = payerId === currentUserId;
  return {
    ...tx,
    payerId,
    isPayer,
    payerName: isPayer ? "Bạn" : tx.payer?.fullName || tx.payerName || "Thành viên",
    status: tx.status || (tx.isPaid ? "PAID" : "UNPAID"),
    isPaid: typeof tx.isPaid === "boolean" ? tx.isPaid : tx.status === "PAID",
    sharingMembers: (tx.sharingMembers || []).map((m) => ({
      ...m,
      userId: m.userId || m.id,
      userName: m.userId === currentUserId ? "Bạn" : m.fullName || m.userName || "Thành viên",
      amount: m.shareAmount ?? m.amount ?? 0,
      isPaid: typeof m.isPaid === "boolean" ? m.isPaid : false,
    })),
  };
}

/** Phần của người dùng trong một hóa đơn (0 nếu không được chia). */
export function myShareOf(tx, currentUserId) {
  const mine = tx.sharingMembers?.find((m) => m.userId === currentUserId);
  return mine ? mine.amount : tx.myShare?.shareAmount ?? 0;
}

/**
 * Tải hóa đơn của các nhóm, mới nhất trước.
 * allPages = false chỉ lấy trang đầu mỗi nhóm (đủ cho "Hóa đơn gần đây").
 * Kết quả của lần tải cũ không ghi đè lên lần tải mới.
 */
export function useGroupTransactions(groupIds, { userId, allPages = true, pageSize = 100, revision = 0 } = {}) {
  const [transactions, setTransactions] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [retry, setRetry] = useState(0);
  const idsKey = JSON.stringify([...groupIds].sort());

  useEffect(() => {
    let active = true;
    const ids = JSON.parse(idsKey);
    setTransactions([]);
    setError("");
    if (!userId || ids.length === 0) {
      setLoading(false);
      return undefined;
    }
    setLoading(true);
    (async () => {
      try {
        const results = await Promise.all(ids.map(async (id) => {
          const items = [];
          let page = 0;
          let totalPages = 1;
          do {
            if (!active) return [];
            const result = await groupApi.getGroupTransactions(id, { page, size: pageSize, sort: "createdAt,desc" });
            items.push(...(result.content || []).map((tx) => normalizeTransaction({ ...tx, groupId: tx.groupId || id }, userId)));
            totalPages = result.totalPages || 1;
            page++;
          } while (allPages && page < totalPages);
          return items;
        }));
        if (active) setTransactions(results.flat().sort((a, b) => new Date(b.createdAt) - new Date(a.createdAt)));
      } catch (err) {
        if (active) setError(err.response?.data?.message || "Không tải được hóa đơn.");
      } finally {
        if (active) setLoading(false);
      }
    })();
    return () => { active = false; };
  }, [idsKey, userId, allPages, pageSize, revision, retry]);

  return { transactions, loading, error, retry: () => setRetry((v) => v + 1) };
}
