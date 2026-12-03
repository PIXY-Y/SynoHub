# SynoHub 共用文件夹和旧数据迁移

## 新用户：从第一个套件起就生效

每个 SynoHub 自建套件只有两种选择：需要让用户看到文件，就在 DSM 的 `conf/resource` 声明并复用同名共享 **`SynoHub`**，只在自己的子目录创建数据；不需要共享，就使用套件私有目录（如 `SYNOPKG_PKGVAR`）。不要在安装或启动脚本中创建独立的顶层共享。它只约束套件默认位置，不改变用户选择的下载目标，也不迁移 DSM 原有的共享文件夹。

新增读写此共享的自建套件时，一并核对 [BT 的根目录 ACL 校验](../bt/worker/layout.go)与测试：按套件系统账号授权，不要以通配符或给普通用户根目录写权的方式放行。

套件独立出包和 Android 构建复用同一个布局检查。Android 的 `assembleDebug` / `assembleRelease` 还会检查输出 APK 内的每个 SPK。开发机需要 Python 3.9+；可用 `SYNOHUB_PYTHON` 指定解释器。手动检查本次候选包并从空共享表模拟各安装顺序：

```sh
python3 deploy/layout/verify_package_layout.py --source-only
python3 deploy/layout/verify_package_layout.py --edition full --apk app/build/outputs/apk/full/release/app-full-release.apk --model-orders
python3 deploy/layout/verify_package_layout.py --edition light --apk app/build/outputs/apk/light/release/app-light-release.apk
```

## 已有用户：保留数据与原有任务

新网盘默认目录是 `/SynoHub/网盘`，各服务商在下面创建同名目录。[回收站套件](../recycle/README.md)在 `/SynoHub/回收站` 集中存放新回收的文件（`0.1.0-7` 起）。旧版暂存项仍按原记录恢复。新机使用 Connect 套件的私有配网文件，旧机保留原配网共享兼容；没有自动搬动密钥，**不要把配网文件放入普通用户都可读的共享文件夹**。旧版本已经注册的 OpenList `/NAS` 本地挂载保持原指向，不会在升级时把在途任务重定向到空目录。

BT 新装使用 `/SynoHub/BT`（0.1.3-3 起），其中 `downloads` 是默认下载位置；`inbox`、`metadata` 和 `status` 是管理员与套件专用的控制目录。老机器先在原位置继续工作；任务队列为空后，按 [BT 迁移步骤](../bt/migrate_layout.py) 停 BT、复制并校验内容和权限、切换并确认新心跳。不要在套件仍引用旧共享时把它删掉。旧版配网资料只可保存在私有位置，运行中的 Connect 密钥不属于公共共享。

## 操作前

1. 由管理员备份；检查每个相关套件和各 DSM 账号的活动任务。先停止**正在迁移的**旧服务或在只读快照上运行，保留旧套件、配置和数据库用于回滚。请勿在运行中的任务目录上操作。
2. 同卷、DSM Linux、Python 3、`rsync -aHAX` 和 `synoacltool`。工具按文件核对 SHA-256、所有者、组、模式、扩展属性及 DSM ACL，拒绝跨挂载、软链接或特殊节点。没有这些条件时保留旧共享。
3. kind 对照：`cloud-payload` 为 `SynoHubCloud/payload → SynoHub/旧网盘数据`；`drive` 为 `SynoHubDrive → SynoHub/网盘`。此通用工具对 `bt`、`provision` 只作私有备份；切换 BT 控制目录请用上述 BT 专用工具。文件名和凭据不出现在正常运行的摘要中。

```sh
python3 migrate.py --volume /volume1 --kind cloud-payload plan
python3 migrate.py --volume /volume1 --kind cloud-payload stage
python3 migrate.py --volume /volume1 --kind cloud-payload verify
```

`stage` 只向卷根下 **不属于任何共享文件夹** 的管理员私有 `@SynoHub-layout-private` 生成副本；不覆盖、不删除源，不清空旧套件，不改套件的数据库路径。现有副本与源不一致时停止。选择正确卷号；多卷不要用跨卷重命名来代替校验。

## 管理员切换和回滚

- 在目标位置明确配置**有效**权限：除核准账号外不可访问，且不能通过父目录删除/替换私有子目录，启用正确的共享级与文件级 ACL。特别检查 `Guest`、普通用户、其他套件的系统用户对配网文件和 BT inbox 的访问。新旧共享的 SMB 授权、加密、快照及回收策略不是文件 ACL，需在 DSM 单独复核。未经核准，**不要发布暂存中的配网凭据**。
- 只在受控维护窗口将已验证数据恢复到正确目标，确认服务确实改用了目标路径，然后执行 `python3 migrate.py --volume /volume1 --kind cloud-payload compare-target`。源与目标不匹配会报错；成功也不会删除源。核实其他 DSM 账户的下载与可读权限后再决定是否手动清理。
- 回滚时停止新服务，把绑定切回一直保留的原路径，启用旧套件。切换后产生的新文件先单独备份核对，不能拿旧副本覆盖。归档未恢复的数据保留在私有暂存；本工具**没有**清除原文件或批量卸载套件的命令。
