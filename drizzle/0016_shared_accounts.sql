ALTER TABLE `self_host_users` ADD COLUMN `kk_uid` text;
--> statement-breakpoint
ALTER TABLE `self_host_users` ADD COLUMN `kk_name` text;
--> statement-breakpoint
ALTER TABLE `self_host_users` ADD COLUMN `kk_ver` integer;
--> statement-breakpoint
CREATE UNIQUE INDEX IF NOT EXISTS `uq_self_host_users_kk` ON `self_host_users` (`kk_uid`);
