import { defineConfig } from "vite";

// Tauri expects a fixed dev-server port and verbose-friendly output.
export default defineConfig({
  // Vite's own clear-screen swallows Rust compiler errors during `tauri dev`.
  clearScreen: false,
  server: {
    port: 1420,
    strictPort: true,
    watch: {
      // src-tauri is built by Cargo, not Vite.
      ignored: ["**/src-tauri/**"],
    },
  },
  build: {
    target: "es2021",
    minify: "esbuild",
    sourcemap: false,
  },
});
