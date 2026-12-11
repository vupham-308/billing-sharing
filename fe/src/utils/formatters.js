export function formatVND(amount) {
  if (amount === undefined || amount === null || isNaN(amount)) return "0 ₫";
  const num = Math.round(Number(amount));
  return new Intl.NumberFormat("vi-VN", {
    style: "currency",
    currency: "VND",
    maximumFractionDigits: 0,
  }).format(num);
}

export function formatNumber(amount) {
  if (amount === undefined || amount === null || isNaN(amount)) return "0";
  return new Intl.NumberFormat("vi-VN").format(Math.round(Number(amount)));
}

export function formatDate(dateString) {
  if (!dateString) return "";
  const d = new Date(dateString);
  if (isNaN(d.getTime())) return dateString;
  return new Intl.DateTimeFormat("vi-VN", {
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  }).format(d);
}

export function formatShortDate(dateString) {
  if (!dateString) return "";
  const d = new Date(dateString);
  if (isNaN(d.getTime())) return dateString;
  return new Intl.DateTimeFormat("vi-VN", {
    day: "2-digit",
    month: "2-digit",
  }).format(d);
}

/** "180.000 đ": cách viết tiền dùng trong giao diện mới. */
export function formatMoney(amount) {
  return `${formatNumber(amount)} đ`;
}

/** "Hôm nay 18:40", "Hôm qua", "12/11". */
export function formatRelativeDay(dateString) {
  if (!dateString) return "";
  const d = new Date(dateString);
  if (isNaN(d.getTime())) return dateString;
  const startOf = (x) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const days = Math.round((startOf(new Date()) - startOf(d)) / 86400000);
  const time = new Intl.DateTimeFormat("vi-VN", { hour: "2-digit", minute: "2-digit" }).format(d);
  if (days === 0) return `Hôm nay ${time}`;
  if (days === 1) return `Hôm qua ${time}`;
  return formatShortDate(dateString);
}

/** Chữ cái đầu của tên cuối (kiểu tên Việt): "Nguyễn Văn Minh" → "M". */
export function initialOf(name) {
  const parts = String(name || "").trim().split(/\s+/);
  return (parts[parts.length - 1] || "?").slice(0, 1).toUpperCase();
}
