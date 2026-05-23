// 轻量 Toast 提示。

type ToastKind = "success" | "error" | "info";

const ICONS: Record<ToastKind, string> = {
  success: "✓",
  error: "!",
  info: "i",
};

const root = document.getElementById("toast-root") as HTMLElement;

/** 弹出一条 Toast,数秒后自动消失。 */
export function toast(message: string, kind: ToastKind = "info", duration = 3200): void {
  const el = document.createElement("div");
  el.className = `toast toast--${kind}`;

  const icon = document.createElement("span");
  icon.className = "toast__icon";
  icon.textContent = ICONS[kind];

  const text = document.createElement("span");
  text.className = "toast__text";
  text.textContent = message;

  el.append(icon, text);
  root.appendChild(el);

  const remove = () => {
    el.classList.add("is-leaving");
    el.addEventListener("animationend", () => el.remove(), { once: true });
    // 兜底:动画事件未触发也能移除
    setTimeout(() => el.remove(), 400);
  };
  setTimeout(remove, duration);
}
