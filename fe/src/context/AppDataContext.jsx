import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import { useAuth } from "./AuthContext";
import { groupApi, transactionApi, paymentRequestApi, paymentInfoApi } from "../services/api";
import CreateTransactionModal from "../components/modals/CreateTransactionModal";
import CreateGroupModal from "../components/modals/CreateGroupModal";
import VietQrModal from "../components/modals/VietQrModal";
import PaymentInfoModal from "../components/modals/PaymentInfoModal";
import AddGroupMemberModal from "../components/modals/AddGroupMemberModal";

const AppDataContext = createContext(null);

const OPEN_STATUSES = ["PENDING", "WAITING_APPROVE"];

/**
 * Dữ liệu dùng chung cho các trang người dùng (nhóm, công nợ, tài khoản nhận tiền)
 * cùng các hộp thoại thêm hóa đơn, tạo nhóm, VietQR, tài khoản ngân hàng, thành viên.
 */
export function AppDataProvider({ children }) {
  const { user, refreshUser } = useAuth();
  const userId = user?.id;
  const requestRef = useRef(0);

  const [groups, setGroups] = useState([]);
  const [debts, setDebts] = useState([]);
  const [credits, setCredits] = useState([]);
  const [paymentInfo, setPaymentInfo] = useState(null);
  const [loaded, setLoaded] = useState(false);
  const [transactionRevision, setTransactionRevision] = useState(0);
  const [settlingGroupId, setSettlingGroupId] = useState(null);

  const [addBill, setAddBill] = useState(null); // { groupId } khi đang mở
  const [isGroupModalOpen, setIsGroupModalOpen] = useState(false);
  const [qrData, setQrData] = useState(null);
  const [isPaymentInfoOpen, setIsPaymentInfoOpen] = useState(false);
  const [memberGroup, setMemberGroup] = useState(null);
  const [toast, setToast] = useState("");
  const toastTimer = useRef(null);

  const showToast = useCallback((message) => {
    setToast(message);
    clearTimeout(toastTimer.current);
    toastTimer.current = setTimeout(() => setToast(""), 4000);
  }, []);
  useEffect(() => () => clearTimeout(toastTimer.current), []);

  const reload = useCallback(async () => {
    if (!userId) return;
    const requestId = ++requestRef.current;
    const [groupsData, debtsData, creditsData, infoData] = await Promise.allSettled([
      groupApi.getGroups(),
      paymentRequestApi.getMyDebts(),
      paymentRequestApi.getMyCredits(),
      paymentInfoApi.getMyInfo(),
    ]);
    if (requestId !== requestRef.current) return;

    setPaymentInfo(infoData.status === "fulfilled" && infoData.value?.accountNumber ? infoData.value : null);
    if (groupsData.status === "fulfilled" && Array.isArray(groupsData.value)) {
      setGroups(groupsData.value.map((g) => ({ ...g, myBalance: g.myBalanceInGroup ?? g.myBalance ?? 0 })));
    }
    // Yêu cầu bị admin hủy không còn phải trả: ẩn khỏi danh sách công nợ.
    if (debtsData.status === "fulfilled" && Array.isArray(debtsData.value)) {
      setDebts(debtsData.value.filter((d) => d.status !== "CANCELLED").map((d) => ({
        ...d,
        toUserName: d.creditor?.fullName || d.toUserName || "Người nhận",
      })));
    }
    if (creditsData.status === "fulfilled" && Array.isArray(creditsData.value)) {
      setCredits(creditsData.value.filter((c) => c.status !== "CANCELLED").map((c) => ({
        ...c,
        fromUserName: c.debtor?.fullName || c.fromUserName || "Người chuyển",
      })));
    }
    setLoaded(true);
  }, [userId]);

  useEffect(() => {
    if (userId) {
      reload().catch((err) => console.error("Lỗi khi tải dữ liệu:", err));
    } else {
      setGroups([]);
      setDebts([]);
      setCredits([]);
      setPaymentInfo(null);
      setLoaded(false);
    }
    return () => { requestRef.current++; };
  }, [userId, reload]);

  const refreshInBackground = useCallback(() => {
    Promise.all([reload(), refreshUser()]).catch((err) => console.warn("Lỗi tải lại dữ liệu nền:", err));
  }, [reload, refreshUser]);

  const createTransaction = async (formData) => {
    try {
      await transactionApi.createTransaction(formData.groupId, {
        title: formData.title,
        totalAmount: formData.totalAmount,
        shares: formData.shares,
      });
      showToast("Đã thêm hóa đơn.");
      setTransactionRevision((value) => value + 1);
      refreshInBackground();
    } catch (err) {
      showToast(err.response?.data?.message || err.message || "Tạo hóa đơn thất bại");
      throw err;
    }
  };

  const createGroup = async (formData) => {
    try {
      const res = await groupApi.createGroup({ name: formData.name, summaryDayOfMonth: formData.summaryDayOfMonth });
      showToast(`Đã tạo nhóm "${res.name}".`);
      const updated = await groupApi.getGroups();
      setGroups((updated || []).map((g) => ({ ...g, myBalance: g.myBalanceInGroup ?? 0 })));
      return res;
    } catch (err) {
      showToast(err.response?.data?.message || err.message || "Tạo nhóm thất bại");
      throw err;
    }
  };

  const settleEarly = async (group) => {
    const confirmed = window.confirm(
      `Chốt sổ sớm nhóm "${group.name}"? Hệ thống sẽ tạo sao kê và gửi email cho mọi người ngay.`
    );
    if (!confirmed) return;
    setSettlingGroupId(group.id);
    try {
      const result = await groupApi.settleEarly(group.id);
      const created = result?.paymentRequestsCreated ?? 0;
      showToast(result?.statementQueued
        ? `Đã chốt sổ nhóm "${group.name}" (${created} khoản cần chuyển).`
        : `Nhóm "${group.name}" không có khoản nợ cần chốt.`);
      await Promise.all([reload(), refreshUser()]);
    } catch (err) {
      showToast(err.response?.data?.message || "Không thể chốt sổ sớm.");
    } finally {
      setSettlingGroupId(null);
    }
  };

  const openQr = async (debt) => {
    try {
      const qr = await paymentRequestApi.getQr(debt.id);
      setQrData({
        id: debt.id,
        paymentRequestId: debt.id,
        bankCode: qr.bankCode,
        accountNumber: qr.accountNumber,
        accountHolderName: qr.accountHolderName,
        amount: qr.amount,
        description: qr.description,
        qrUrl: qr.qrUrl,
        mode: "PAYMENT_REQUEST",
        status: qr.status || debt.status,
        transactionTitle: qr.transactionTitle || debt.transactionTitle,
        groupName: qr.groupName || debt.groupName,
        creditorName: qr.creditorName || debt.toUserName,
        originalAmount: qr.originalAmount ?? debt.originalAmount,
        nettedAmount: qr.nettedAmount ?? debt.nettedAmount,
        breakdown: qr.breakdown ?? debt.breakdown,
      });
    } catch (err) {
      showToast(err.response?.data?.message || "Người nhận chưa cài tài khoản ngân hàng nên chưa tạo được mã QR.");
    }
  };

  const previewPersonalQr = () => {
    if (!paymentInfo?.accountNumber) {
      setIsPaymentInfoOpen(true);
      return;
    }
    setQrData({
      id: "personal-qr",
      mode: "PERSONAL",
      bankCode: paymentInfo.bankCode,
      accountNumber: paymentInfo.accountNumber,
      accountHolderName: paymentInfo.accountHolderName,
      amount: 0,
      description: `Billing Sharing ${user?.fullName || user?.name || "thanh toan"}`,
      qrUrl: paymentInfo.qrUrl || undefined,
    });
  };

  const confirmPaid = async (paymentRequestId) => {
    try {
      const response = await paymentRequestApi.confirmPaid(paymentRequestId);
      setDebts((prev) => prev.map((d) => (d.id === paymentRequestId ? { ...d, status: "WAITING_APPROVE" } : d)));
      showToast("Đã báo chuyển khoản. Chờ người nhận xác nhận.");
      return response;
    } catch (err) {
      showToast(err.response?.data?.message || "Không thể báo đã chuyển khoản.");
      throw err;
    }
  };

  const refreshQrStatus = useCallback(async (paymentRequestId) => {
    const detail = await paymentRequestApi.getDetail(paymentRequestId);
    setDebts((prev) => prev.map((d) => (d.id === paymentRequestId ? { ...d, status: detail.status } : d)));
    setQrData((prev) => (prev?.paymentRequestId === paymentRequestId ? { ...prev, status: detail.status } : prev));
    return detail;
  }, []);

  const approveCredit = async (paymentRequestId) => {
    try {
      await paymentRequestApi.approve(paymentRequestId);
      setCredits((prev) => prev.map((c) => (c.id === paymentRequestId ? { ...c, status: "COMPLETED" } : c)));
      refreshUser();
      showToast("Đã xác nhận nhận tiền.");
    } catch (err) {
      showToast(err.response?.data?.message || "Không thể xác nhận nhận tiền.");
    }
  };

  const rejectCredit = async (paymentRequestId) => {
    try {
      await paymentRequestApi.reject(paymentRequestId);
      setCredits((prev) => prev.map((c) => (c.id === paymentRequestId ? { ...c, status: "PENDING" } : c)));
      showToast("Đã báo chưa nhận được tiền.");
    } catch (err) {
      showToast(err.response?.data?.message || "Không thể cập nhật.");
    }
  };

  const savePaymentInfo = async (data) => {
    try {
      const res = await paymentInfoApi.saveMyInfo(data);
      setPaymentInfo(res);
      showToast("Đã lưu tài khoản nhận tiền.");
    } catch (err) {
      showToast(err.response?.data?.message || err.message || "Không thể lưu tài khoản nhận tiền.");
      throw err;
    }
  };

  const openDebts = useMemo(() => debts.filter((d) => OPEN_STATUSES.includes(d.status)), [debts]);
  const openCredits = useMemo(() => credits.filter((c) => OPEN_STATUSES.includes(c.status)), [credits]);

  const value = {
    user, loaded, groups, setGroups, debts, credits, openDebts, openCredits, paymentInfo,
    totalYouOwe: openDebts.reduce((sum, d) => sum + (d.amount || 0), 0),
    totalOwedToYou: openCredits.reduce((sum, c) => sum + (c.amount || 0), 0),
    transactionRevision, bumpTransactions: () => setTransactionRevision((v) => v + 1),
    reload, showToast, settlingGroupId, settleEarly, openQr, approveCredit, rejectCredit, previewPersonalQr,
    openAddBill: (groupId = null) => setAddBill({ groupId }),
    openCreateGroup: () => setIsGroupModalOpen(true),
    openPaymentInfo: () => setIsPaymentInfoOpen(true),
    openAddMember: setMemberGroup,
  };

  return (
    <AppDataContext.Provider value={value}>
      {children}

      {toast && (
        <div role="status" className="fixed left-4 right-4 bottom-[calc(96px+env(safe-area-inset-bottom))] lg:left-auto lg:right-6 lg:bottom-6 z-[60] bg-ink text-white px-4 py-3 rounded-xl shadow-lg text-sm font-medium">
          {toast}
        </div>
      )}

      {memberGroup && (
        <AddGroupMemberModal
          key={memberGroup.id}
          group={memberGroup}
          onClose={() => setMemberGroup(null)}
          onMembersChanged={(groupId, members) => {
            setGroups((prev) => prev.map((g) => (g.id === groupId ? { ...g, members, memberCount: members.length } : g)));
          }}
        />
      )}
      <CreateTransactionModal
        isOpen={addBill !== null}
        onClose={() => setAddBill(null)}
        groups={groups}
        defaultGroupId={addBill?.groupId}
        onSubmit={createTransaction}
        currentUserId={userId}
      />
      <CreateGroupModal isOpen={isGroupModalOpen} onClose={() => setIsGroupModalOpen(false)} onSubmit={createGroup} />
      <VietQrModal
        isOpen={qrData !== null}
        onClose={() => setQrData(null)}
        qrData={qrData}
        onConfirmPaid={confirmPaid}
        onRefreshStatus={refreshQrStatus}
      />
      <PaymentInfoModal
        isOpen={isPaymentInfoOpen}
        onClose={() => setIsPaymentInfoOpen(false)}
        currentInfo={paymentInfo}
        onSave={savePaymentInfo}
        isForceSetup={false}
      />
    </AppDataContext.Provider>
  );
}

export function useAppData() {
  const context = useContext(AppDataContext);
  if (!context) throw new Error("useAppData phải dùng bên trong AppDataProvider");
  return context;
}
