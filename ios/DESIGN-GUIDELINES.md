# Genn AI 的 iOS 设计与开发指南

以「信息、角色、朋友圈、我的」为一级入口。功能位置与安卓版本保持对应，导航、菜单、搜索和设置交给 SwiftUI 的系统组件。页面用系统字号、语义文字颜色和间距区分层级，把主题色集中用在当前选中项、发送键和主要操作上。系统组件会根据 iOS 版本、显示设置和设备尺寸调整外观。 [Apple 设计原则](https://developer.apple.com/design/human-interface-guidelines/design-principles) · [布局](https://developer.apple.com/design/human-interface-guidelines/layout) · [采用 Liquid Glass](https://developer.apple.com/documentation/technologyoverviews/adopting-liquid-glass)

## 页面布局与操作

| 页面 | 设计与开发建议 |
| --- | --- |
| 信息 | 导航标题保留新增会话，用系统搜索过滤会话。每行优先呈现角色名、末条消息和时间。会话列表为空时给出「新建对话」入口。 |
| 聊天 | 导航栏展示头像和角色名称，点标题进入资料卡。把模型切换、深度思考和会话管理放入工具栏。输入区保留附件、输入和发送，发送后原位显示停止。用户向上阅读历史时保留阅读位置，提供回到最新消息的入口。 |
| 角色和资料卡 | 列表突出头像、角色名和一句简介。资料卡先展示名称和「发消息」「通话」，再分组展示角色设定与模型来源。编辑和删除放入菜单，删除前清楚说明影响。 |
| 朋友圈 | 用系统分段控件切换动态和记忆。在页面顶部显示当前身份，发布入口放在工具栏。空状态提供可以直接执行的操作。 |
| 我的和设置 | 用分组列表分别呈现身份、聊天、模型和数据。设置使用系统开关及短说明。系统权限不足时，在用户尝试相关功能后引导到系统设置。 |

主操作区域按至少 44 × 44 pt 设计。图标按钮设置 VoiceOver 标签。长文本支持动态字体和换行。普通文本与背景的对比度按至少 4.5∶1 检查，尤其关注渐变背景上的时间、说明与空状态。在深浅外观、更大字体、增强对比度和减少透明度打开时各检查一遍。在 iPad 上约束正文阅读宽度，会话列表和详情适合使用分栏。 [工具栏](https://developer.apple.com/design/human-interface-guidelines/toolbars) · [标签栏](https://developer.apple.com/design/human-interface-guidelines/tab-bars) · [无障碍](https://developer.apple.com/design/human-interface-guidelines/accessibility)

## 灵动岛与锁屏生成状态

用户在前台发起文字对话时，系统允许则创建 Live Activity。灵动岛紧凑态显示状态图标，展开后显示文字。锁屏显示应用名和状态，点按返回当前身份下对应的会话。WidgetKit 扩展以 `ActivityKit` 的共享状态渲染，更新按生成阶段推进，接到第一段正文后显示「正在整理回复」。成功时短暂显示「回复已完成」，停止或失败时结束活动，详细原因在聊天页显示。活动数据只包含状态、语言和随机标识，不包含角色名、消息或思考内容。 [Live Activities 设计指南](https://developer.apple.com/design/human-interface-guidelines/live-activities) · [ActivityKit 实现指南](https://developer.apple.com/documentation/activitykit/displaying-live-data-with-live-activities)

生成时切到后台，应用通过 UIKit 申请有限的执行时间。系统收回执行时间时，取消生成并保存已收到的正文。还没收到正文时，返回会话可看到重试提示。iOS 决定执行时长，强制退出后应用进程里的生成会停止。「我的 → 设置 → 聊天」可单独关闭灵动岛和锁屏展示。 [延长应用后台执行时间](https://developer.apple.com/documentation/uikit/extending-your-app-s-background-execution-time)

## 可关闭的思考内容

| 模型服务 | 聊天中的显示方式 |
| --- | --- |
| DeepSeek 官方兼容模型 | 展示服务流式返回的公开 `reasoning_content`，标题为「DeepSeek 思考过程」。 |
| Claude 官方支持自适应思考的模型 | 会话开启「深度思考」后，按开关请求服务提供的摘要或省略思考展示。摘要标题为「Claude 思考摘要」。 |
| Apple 智能、本地模型与其他服务 | 正常显示回复正文。 |

思考内容在对应回复中折叠，带来源标签。关闭「显示模型思考内容」会立即隐藏历史思考和当前流式内容，随后回复只保存正文。深度思考仍通过会话工具栏控制，附件和输入键的位置固定。接入新供应商时，先核对官方文档定义的用户可见字段和模型范围，再为该来源增加解析和展示。 [DeepSeek 思考模式](https://api-docs.deepseek.com/guides/thinking_mode/) · [Claude 思考摘要](https://platform.claude.com/docs/en/build-with-claude/thinking)

## 验收场景

- 逐项检查发送、切到后台、点按活动返回、停止、失败和后台执行时间用尽。带灵动岛的 iPhone 检查紧凑和展开态，其他受支持设备检查锁屏卡片。
- 关闭实时活动后，确认活动消失且聊天继续。在 iOS 设置禁用实时活动时，确认应用内仍显示生成进度。
- 使用可返回公开思考内容的模型，检查正在生成和已保存的回复。关闭思考内容后确认历史折叠项立即隐藏，重启后开关仍保持关闭，新的回复只保存正文。
