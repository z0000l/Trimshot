// 空状态投放区 + 全窗拖拽投放高亮层。

import { getCurrentWebview } from "@tauri-apps/api/webview";
import { pickFiles } from "../api";
import { t } from "../i18n";

export interface DropHandlers {
  onFiles(paths: string[]): void;
}

const dropzone = document.getElementById("dropzone") as HTMLElement;
const pickBtn = document.getElementById("pick-files-btn") as HTMLButtonElement;
const overlay = document.getElementById("drop-overlay") as HTMLElement;
const overlayText = overlay.querySelector(".drop-overlay__text") as HTMLElement;

let handlers: DropHandlers;

export function mountDropzone(h: DropHandlers): void {
  handlers = h;

  pickBtn.addEventListener("click", (e) => {
    e.stopPropagation();
    void openPicker();
  });
  dropzone.addEventListener("click", () => void openPicker());

  void setupTauriDragDrop();
}

async function openPicker(): Promise<void> {
  try {
    const paths = await pickFiles();
    if (paths.length) handlers.onFiles(paths);
  } catch (err) {
    console.error("选择文件失败", err);
  }
}

async function setupTauriDragDrop(): Promise<void> {
  try {
    const webview = getCurrentWebview();
    await webview.onDragDropEvent((event) => {
      const payload = event.payload;
      if (payload.type === "enter") {
        showOverlay(payload.paths.length);
      } else if (payload.type === "over") {
        showOverlay();
      } else if (payload.type === "leave") {
        hideOverlay();
      } else if (payload.type === "drop") {
        hideOverlay();
        if (payload.paths.length) handlers.onFiles(payload.paths);
      }
    });
  } catch (err) {
    console.error("拖拽监听注册失败", err);
  }
}

function showOverlay(count?: number): void {
  if (count !== undefined) {
    overlayText.textContent = count > 0 ? t("overlay.dropN", { n: count }) : t("overlay.drop");
  }
  overlay.classList.add("is-active");
}

function hideOverlay(): void {
  overlay.classList.remove("is-active");
}
