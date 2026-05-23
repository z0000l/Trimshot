// 左侧文件队列。

import type { ItemStatus, QueueItem } from "../types";
import { t } from "../i18n";

export interface QueueHandlers {
  onSelect(id: string): void;
  onRemove(id: string): void;
  onAdd(): void;
  onClear(): void;
}

const listEl = document.getElementById("queue-list") as HTMLElement;
const countEl = document.getElementById("queue-count") as HTMLElement;
const addBtn = document.getElementById("queue-add") as HTMLButtonElement;
const clearBtn = document.getElementById("queue-clear") as HTMLButtonElement;

let handlers: QueueHandlers;

// 状态图标(纯字符无翻译);文字 label 走 i18n。
const STATUS_ICON: Record<ItemStatus, string> = {
  pending: "",
  ready: "●",
  exporting: "⋯",
  exported: "✓",
  error: "!",
};

export function mountQueue(h: QueueHandlers): void {
  handlers = h;
  addBtn.addEventListener("click", () => handlers.onAdd());
  clearBtn.addEventListener("click", () => handlers.onClear());

  // 事件委托:卡片点击 / 移除按钮
  listEl.addEventListener("click", (e) => {
    const target = e.target as HTMLElement;
    const card = target.closest(".queue-card") as HTMLElement | null;
    if (!card) return;
    const id = card.dataset.id;
    if (!id) return;
    if (target.closest(".queue-card__remove")) {
      e.stopPropagation();
      handlers.onRemove(id);
    } else {
      handlers.onSelect(id);
    }
  });
}

/** 整体重建队列列表。 */
export function renderQueue(items: QueueItem[], currentId: string | null): void {
  countEl.textContent = String(items.length);
  listEl.replaceChildren();

  items.forEach((item, idx) => {
    const card = document.createElement("div");
    card.className = "queue-card" + (item.id === currentId ? " is-selected" : "");
    card.dataset.id = item.id;
    card.style.animationDelay = `${Math.min(idx, 14) * 26}ms`;
    card.setAttribute("role", "option");
    card.setAttribute("aria-selected", String(item.id === currentId));

    const thumb = document.createElement("img");
    thumb.className = "queue-card__thumb";
    thumb.src = item.preview;
    thumb.alt = "";

    const meta = document.createElement("div");
    meta.className = "queue-card__meta";
    const name = document.createElement("div");
    name.className = "queue-card__name";
    name.textContent = item.name;
    name.title = item.name;
    const dims = document.createElement("div");
    dims.className = "queue-card__dims num";
    dims.textContent = `${item.width} × ${item.height}`;
    meta.append(name, dims);

    const status = makeStatusDot(item.status);

    const remove = document.createElement("button");
    remove.className = "queue-card__remove";
    remove.textContent = "×";
    remove.title = t("queue.removeTitle");
    remove.dataset.i18nTitle = "queue.removeTitle";
    remove.setAttribute("aria-label", t("queue.removeOf", { name: item.name }));

    card.append(thumb, meta, status, remove);
    listEl.appendChild(card);
  });
}

/** 仅更新选中态,不重建 DOM(避免重播入场动画)。 */
export function setSelected(currentId: string | null): void {
  for (const el of listEl.querySelectorAll<HTMLElement>(".queue-card")) {
    const selected = el.dataset.id === currentId;
    el.classList.toggle("is-selected", selected);
    el.setAttribute("aria-selected", String(selected));
  }
}

/** 仅更新某张图片的状态徽标。 */
export function setItemStatus(id: string, status: ItemStatus): void {
  const card = listEl.querySelector<HTMLElement>(`.queue-card[data-id="${cssEscape(id)}"]`);
  if (!card) return;
  const old = card.querySelector(".status-dot");
  old?.replaceWith(makeStatusDot(status));
}

function makeStatusDot(status: ItemStatus): HTMLElement {
  const dot = document.createElement("span");
  dot.className = `status-dot status-dot--${status}`;
  dot.textContent = STATUS_ICON[status];
  const k = `queue.status.${status}`;
  dot.dataset.i18nTitle = k; // 语言切换时 applyDom 自动同步 title
  dot.title = t(k);
  return dot;
}

/** id 即文件路径,含反斜杠等,用作选择器时需转义。 */
function cssEscape(value: string): string {
  if (typeof CSS !== "undefined" && typeof CSS.escape === "function") {
    return CSS.escape(value);
  }
  return value.replace(/["\\]/g, "\\$&");
}
