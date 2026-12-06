# M06 在线阅览

成员3的实现基于公共 dev 中的档案、附件版本、若依权限及 M12 会话服务。页面沿用若依表格、表单和按钮，小程序沿用现有卡片和请求状态组件。

## 部署

已有数据库先确认最新 dev 的 M01、M02、M13 迁移及 `sql/arc_m02_version_use.sql` 已执行，再执行 `sql/m06_reading.sql`。该增量脚本可重复运行，不清空档案、版本或既有规则；不要在已有库重跑 `setup_qrs.sql`。检索正文现在也受 M06 格式规则约束，因此升级时须一并执行 M06 脚本。

附件继续使用 `archive.file-root`。预览件使用独立的 `archive.preview-root`，默认是附件目录旁的 `archivePreviews`。两个目录均须放在私有位置，不配置为静态资源或公开下载目录。运行账号应具有相应读写权限。中文阅读副本和水印使用操作系统中文字体；Windows 使用 Microsoft YaHei，其他系统需安装可用中文字体。

启动后菜单新增「档案阅览」「预览规则」。给普通角色授予 `archiveFileView` 后，按需分别授予 `archiveView`、`archiveFilePreview`、`archiveFileDownload`、`archiveFilePrint`；同时在 M13 配置 VIEW、PREVIEW、DOWNLOAD、PRINT 的档案范围和账号密级。仅题名、禁止下载、禁止打印、部门/分类范围及授权有效期均由统一的 `ArchivePermissionService` 判断。规则管理需要 `archivePreviewRule`。

复制需要 `archiveReadingCopy`、`archiveAdd`、`archiveFileUpload`、`archiveFileDownload`；移动需要 `archiveReadingMove`、`archiveEdit`。普通角色默认不会因为执行脚本而自动得到这些权限。

微信 AppID 通过开发者工具的本地 `project.config.json` 配置；AppSecret 只放在被 Git 忽略的服务端 `config/application-local.yml` 或环境变量。使用本地配置时启用 `druid,local` profile。AppID / AppSecret 是小程序应用凭证，不是平台用户的账号密码。首次使用仍通过 M12 的个人绑定二维码和平台口令绑定账号。

## 操作

1. PC 从「档案检索」的“阅览”或「档案阅览」打开档案附件；已有附件与历史版本页面的预览、下载、打印入口也进入同一受控流程。
2. 阅读器支持分页、输入页码、缩放、旋转、全屏和水印。点击打印或打印预览后，全部授权页面加载完成即自动打开浏览器打印窗口；取消后可点击“打印”重试。任一页面加载失败不会自动打印残缺内容。
3. 下载原件单独授权，可选择最多20个有效附件打包下载。每个附件都先校验权限、规则、版本和原文摘要，任一校验失败则不开始输出 ZIP。
4. PC 阅览详情不再展示“复制与移动”区域，仅保留附件阅览、下载和打印。原复制移动服务及权限校验保留。
5. 「预览规则」按文件格式维护允许的预览、下载、打印和水印。支持新增、修改、停用、按名称/格式/状态组合查询、排序、详情、Excel导入导出、打印清单及数量统计。停用承担删除的业务语义，不直接抹掉既有规则。
6. 导入使用页面模板，布尔列填“是/否”，状态填 `active/disabled`。同格式更新，整批校验后在事务中保存；重复格式或无效行不部分写入。
7. 小程序从查档结果进入阅览，分页显示阅读副本，按权限下载并通过微信文件导出功能交给用户。关闭页面、退到后台或切换账号会清理临时预览文件；不写入持久档案缓存。

## 格式和可用性

| 格式 | 上传 | 在线预览 | 正文检索 |
|---|---|---|---|
| PDF | M02支持 | PDFBox实际解析，逐页图片 | M05支持可提取文字的PDF |
| JPG/JPEG、PNG、BMP、GIF、TIF/TIFF | M02支持 | ImageIO实际解码，多帧显示首帧 | 不做OCR |
| DOC、DOCX | M02支持 | POI提取正文生成阅读副本 | M05支持 |
| XLS、XLSX | M02支持 | 提取工作表单元格文字生成阅读副本 | 当前不支持 |
| PPT、PPTX | M02支持 | 提取文本框正文生成阅读副本 | 当前不支持 |
| UTF-8 TXT、MD | M02支持 | 按文本内容生成阅读副本 | 当前不支持 |
| WEBP、其他音视频及M02允许格式 | 以M02为准 | 当前无解析器，不能启用预览或打印 | 当前不支持 |

Office阅读副本不保留原文版式、图表和宏，不宣称已实现保真Office到PDF转换。其他格式可以维护仅下载规则。上传允许不等于内容可预览，文件名后缀也不代表可用性：每次利用先核对真实文件存在、大小、SHA-256，预览还必须通过对应解析器。在线预览限制20MB以内、PDF至多500页、图片至多2400万像素、文本至多50万字符；Office压缩包另有限制，失败会返回明确提示。

文件通过访问与完整性校验但无法解析时，PC 保留阅读器及返回附件列表入口，明确提示重新上传有效文件；下载入口仍按原权限显示，禁止打印无效页面，利用记录记为失败。演示附件 `damaged.pdf` 是仅含23字节非PDF文本的损坏测试样本，不能通过修改预览程序恢复为正常PDF；其余示例文件可正常阅览。小程序接口对解析失败继续返回错误。

## 权限、预览件和记录

PC、小程序、旧附件入口调用同一个 `ArchiveReadingAccess` / `ArchiveReadingService`，复用 M13 的 `ArchiveFileService.openVersion`。小程序身份仅在校验 Bearer 令牌后传入 M13 的 `withUser`，请求结束清理身份。每次获取页面或原文件都重新读取账号状态、当前角色权限、档案授权范围和格式规则。M02已撤销附件、无效版本、已删除档案、失效或已撤销的小程序令牌不能继续读取。无预览权限时，M05不会返回原文命中摘要；被停用或禁止预览格式的附件也不参与正文命中。借阅审批只有在授权接入 M13 后才能赋予原文操作权限，M06 不把借阅状态直接当作下载或打印授权。

原文不因预览发生修改。阅读副本以附件ID、版本、原文摘要分目录保存，`arc_preview_copy` 记录来源版本、原文摘要、预览件路径/摘要、工具和转换说明。PDF逐页渲染、图片规范化、文本/Office正文排版都产生独立PNG；更换版本不会把旧副本当成新版本使用。水印在响应时加入当前账号、日期和规则文字，非公开密级强制加水印。预览响应使用 `Cache-Control: no-store, private`。

`arc_reading_use` 记录档案、附件、版本、账号、时间、动作、结果和原因，同时向 M14 使用的 `arc_audit_event` 追加 `FILE_PREVIEW`、`FILE_DOWNLOAD`、`FILE_PRINT` 事件。复制移动也追加业务事件。本模块不另建可修改或一键清空的审计管理页。

「我的阅览统计」按时间统计本人的预览、下载、打印成功与失败请求，图表和明细共用数据。翻页会计入预览请求；打印次数表示授权打印页面请求，不证明打印机实际输出纸张。控制下载或打印入口不能阻止终端截图、拍照，也不能收回已获准导出的副本。

## 接口

- PC：`/records/reading`、`/{archiveId}`、`/{archiveId}/files`、`/{archiveId}/transfer`、`/{archiveId}/download`、`/statistics`。
- 文件：`/records/reading/{archiveId}/file/{fileId}/version/{version}/viewer`、`/page/{page}`、`/download`；打印使用 `action=print`。
- 规则：`/records/preview-rules` 下的 `list`、`{id}`、`save`、`{id}/disable`、`import`、`export`、`template`、`print`。
- 小程序：`/api/mobile/reading/{archiveId}` 及 `/file/{fileId}/version/{version}/info`、`page/{page}`、`download`；只接受 M12 Bearer 令牌，不接受客户端指定用户。

## 验证

运行 `mvn -pl ruoyi-admin -am package` 和 `node --test tests/*.test.cjs`。微信开发者工具的本机 WCC/WCSC 编译器可验证全部 WXML/WXSS。

接口验证需使用独立测试库，分别用管理员、只有预览权限的普通账号和匿名请求测试：正常PDF/图片/Office/文本、损坏文件、摘要不一致、无下载/打印权、跨档案ID、页码越界、角色权限收回、规则停用、附件撤销、令牌撤销。还需验证规则导入导出与整批回滚、复制后的原件独立保存、正式登记档案不能直接移动，以及成功失败动作均有审计记录。微信真机登录、文件导出与公网HTTPS应在目标微信账号及部署环境中验收。
