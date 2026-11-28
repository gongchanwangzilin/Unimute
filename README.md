# Unimute
由 AI 制作的 Minecraft 加载器。将多个加载器同时兼容，介意的话 你可以不用，但是我们很欢迎您提出意见，但是请不要骂。谢谢您的配合。（具有人工抽样审核和 AI 审核）

## 开发

- 本仓库的规则、契约与目录约定见 [AGENTS.md](AGENTS.md)。
- 每轮交付清单与验证命令见 `docs/round1-delivery.md`（第一轮）、后续轮次同目录。
- 中间表示规范：`docs/ir-spec-v1.md`（权威载体是 `schema/umir-v1.schema.json`）。
- 静态检查规则说明：`docs/static-check-rules.md`。

验收命令（需要 JDK 21+）：

```bash
./gradlew check
```
