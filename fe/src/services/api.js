import axios from "axios";
import { cookieUtils } from "../utils/cookie";
import { createPendingRequests } from "./pendingRequests";

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || "https://billing-api.kaidz.xyz/api/v1";

const api = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    "Content-Type": "application/json",
  },
  withCredentials: true,
});

const sharePending = createPendingRequests();
function read(url, config = {}) {
  const token = cookieUtils.get("token") || localStorage.getItem("token");
  const key = JSON.stringify([token, url, config.params || {}]);
  return sharePending(key, () => api.get(url, config).then((res) => res.data));
}

// Gắn JWT token đọc từ Cookie vào Header của mọi request nếu có
api.interceptors.request.use(
  (config) => {
    const token = cookieUtils.get("token") || localStorage.getItem("token");
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => Promise.reject(error)
);

// Xử lý khi token hết hạn hoặc không hợp lệ (401)
api.interceptors.response.use(
  (response) => response,
  (error) => {
    if (error.response && error.response.status === 401) {
      cookieUtils.remove("token");
      localStorage.removeItem("token");
      window.dispatchEvent(new Event("auth:unauthorized"));

      // Nếu đang ở trang yêu cầu xác thực, chủ động quay về trang đăng nhập /billing-sharing
      if (typeof window !== "undefined" && window.location) {
        const path = window.location.pathname || "";
        const isPublic =
          path === "/" ||
          path === "/billing-sharing" ||
          path.includes("/login") ||
          path.includes("/callback") ||
          path.includes("/verify-email") ||
          path.includes("/reset-password") ||
          path.includes("/guides/");
        if (!isPublic) {
          window.location.replace("/");
        }
      }
    }
    return Promise.reject(error);
  }
);

export const authApi = {
  login: (credentials) => api.post("/auth/login", credentials).then((res) => res.data),
  register: (data) => api.post("/auth/register", data).then((res) => res.data),
  verifyEmail: (token) => api.post("/auth/verify-email", { token }).then((res) => res.data),
  resendVerification: (email) => api.post("/auth/resend-verification", { email }).then((res) => res.data),
  getMe: () => read("/auth/me"),
  forgotPassword: (email) => api.post("/auth/forgot-password", { email }).then((res) => res.data),
  resetPassword: (data) => api.post("/auth/reset-password", data).then((res) => res.data),
  loginGoogle: (data) => api.post("/auth/google", data).then((res) => res.data),
};

export const bankApi = {
  getBanks: () => api.get("/banks").then((res) => res.data),
};

export const groupApi = {
  rename: (id, name) => api.patch(`/groups/${id}/name`, { name }).then((res) => res.data),
  removeMember: (id, userId) => api.delete(`/groups/${id}/members/${userId}`),
  deleteGroup: (id) => api.delete(`/groups/${id}`),
  getGroups: () => read("/groups"),
  getGroup: (id) => read(`/groups/${id}`),
  createGroup: (data) => api.post("/groups", data).then((res) => res.data),
  getMembers: (groupId) => read(`/groups/${groupId}/members`),
  addMember: (groupId, memberData) =>
    api.post(`/groups/${groupId}/members`, memberData).then((res) => res.data),
  settleEarly: (groupId) =>
    api.post(`/groups/${groupId}/settle-early`).then((res) => res.data),
  updateEmailSettings: (groupId, data) => api.put(`/groups/${groupId}/email-settings`, data).then((res) => res.data),
  updateSettlementSettings: (groupId, data) =>
    api.put(`/groups/${groupId}/settlement-settings`, data).then((res) => res.data),
  getGroupTransactions: (groupId, params) =>
    read(`/groups/${groupId}/transactions`, { params }),
};

export const transactionApi = {
  update: (id, data) => api.put(`/transactions/${id}`, data),
  delete: (id) => api.delete(`/transactions/${id}`),
  createTransaction: (groupId, data) =>
    api.post(`/groups/${groupId}/transactions`, data).then((res) => res.data),
  getTransaction: (id) => api.get(`/transactions/${id}`).then((res) => res.data),
};

export const paymentRequestApi = {
  getMyDebts: () => read("/payment-requests", { params: { type: "DEBT" } }),
  getMyCredits: () => read("/payment-requests", { params: { type: "CREDIT" } }),
  getPaymentRequests: (params) => read("/payment-requests", { params }),
  getDetail: (id) => api.get(`/payment-requests/${id}`).then((res) => res.data),
  confirmPaid: (id) => api.post(`/payment-requests/${id}/confirm-payment`).then((res) => res.data),
  approve: (id) => api.post(`/payment-requests/${id}/approve`).then((res) => res.data),
  reject: (id) => api.post(`/payment-requests/${id}/reject`).then((res) => res.data),
  getQr: (id) => api.get(`/payment-requests/${id}/qr`).then((res) => res.data),
};

export const statementApi = {
  getGroupStatements: (groupId) => api.get(`/groups/${groupId}/statements`).then((res) => res.data),
  getStatementDetail: (groupId, periodId) =>
    api.get(`/groups/${groupId}/statements/${periodId}`).then((res) => res.data),
};

export const adminOutboxApi = {
  getOutboxList: (params) => api.get("/admin/outbox", { params }).then((res) => res.data),
  getOutboxDetail: (id) => api.get(`/admin/outbox/${id}`).then((res) => res.data),
  retryOutbox: (id) => api.post(`/admin/outbox/${id}/retry`).then((res) => res.data),
  cancelOutbox: (id) => api.post(`/admin/outbox/${id}/cancel`).then((res) => res.data),
};

export const adminTransactionApi = {
  members: (id) => api.get(`/admin/transactions/${id}/members`).then((res) => res.data),
  list: (params) => api.get("/admin/transactions", { params }).then((res) => res.data),
  groups: () => api.get("/admin/transactions/groups").then((res) => res.data),
  update: (id, data) => api.put(`/admin/transactions/${id}`, data).then((res) => res.data),
  delete: (id, adjustBalances, reason) => api.delete(`/admin/transactions/${id}`, { params: { adjustBalances, reason } }).then((res) => res.data),
};

export const adminReconciliationApi = {
  report: () => api.get("/admin/reconciliation").then((res) => res.data),
  recalculate: (userIds, reason) => api.post("/admin/reconciliation/recalculate-balances", { userIds, reason }).then((res) => res.data),
  markPaid: (shareIds, reason) => api.post("/admin/reconciliation/shares/mark-paid", { shareIds, reason }).then((res) => res.data),
  deleteInterim: (transactionId, reason) => api.post(`/admin/reconciliation/interims/${transactionId}/delete`, { reason }).then((res) => res.data),
};

export const adminPaymentRequestApi = {
  changeStatus: (id, status, reason) => api.put(`/admin/payment-requests/${id}/status`, { status, reason }).then((res) => res.data),
  list: (params) => api.get("/admin/payment-requests", { params }).then((res) => res.data),
  detail: (id) => api.get(`/admin/payment-requests/${id}`).then((res) => res.data),
  complete: (id, reason) => api.post(`/admin/payment-requests/${id}/complete`, { reason }).then((res) => res.data),
  cancel: (id, reason) => api.post(`/admin/payment-requests/${id}/cancel`, { reason }).then((res) => res.data),
};

export const adminStatementApi = {
  list: (groupId) => api.get("/admin/statements", { params: { groupId } }).then((res) => res.data),
  detail: (periodId) => api.get(`/admin/statements/${periodId}`).then((res) => res.data),
  preview: (groupId) => api.post(`/admin/statements/groups/${groupId}/preview`).then((res) => res.data),
  settle: (groupId, reason) => api.post(`/admin/statements/groups/${groupId}/settle`, { reason }).then((res) => res.data),
};

export const adminUserApi = {
  list: (params) => api.get("/admin/users", { params }).then((res) => res.data),
  detail: (id) => api.get(`/admin/users/${id}`).then((res) => res.data),
  setActive: (id, active, reason) => api.post(`/admin/users/${id}/active`, { active, reason }).then((res) => res.data),
};

export const adminAuditApi = {
  list: (params) => api.get("/admin/audit-logs", { params }).then((res) => res.data),
};

export const paymentInfoApi = {
  getMyInfo: () => read("/payment-info/me"),
  saveMyInfo: (data) => api.put("/payment-info/me", data).then((res) => res.data),
};

export default api;
