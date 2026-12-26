# Minis Sync

Лёгкий open-source синхронизатор облачных папок (Google Drive, SFTP, WebDAV, S3 и др.) на базе встроенного **rclone** в едином стиле **Minis App Suite** со встроенным **MCP-сервером** для **Minis AI**.

## Возможности
- **Встроенный свежий `rclone` (`librclone.so`, arm64-v8a)** — вход в Google Drive в 1 клик через браузер, поддержка расшаренных папок (`root_folder_id` / `shared_with_me`), импорт `rclone.conf`.
- **Режимы синхронизации**: двусторонняя (`bisync`), выгрузка (`copy`/`sync`), скачивание, автоматическая защита `.nomedia`, расписание.
- **Встроенный MCP-сервер (JSON-RPC 2.0 Streamable HTTP, порт `8798`)** с Bearer-токеном:
  - полный доступ для Minis AI: `sync_status`, `sync_list_remotes`, `sync_list_tasks`, `sync_upsert_task`, `sync_delete_task`, `sync_run`, `sync_run_all`, `sync_logs`, `sync_ls`, `sync_copy`, `sync_mkdir`, `sync_about`.
- **Единый стиль Minis App Suite**: 2-уровневый Settings hub, тема Minis Launcher, защита отпечатком пальца (не блокирует MCP), самообновление APK из папки.

## Лицензия
**GPL-3.0-only** (встроенный `rclone` — **MIT**)
