# FinFlow · 企业费用报销与预算管理

员工提交差旅或采购报销时，FinFlow 会先占用部门当月预算。经理初审、财务复核通过后，占用转为支出。撤回或驳回时，额度退回可用余额。月末，财务可以核对预算、流水和报销单，发现差额时暂停结账。

项目基于 [ELADMIN JPA 版](https://github.com/elunez/eladmin) 二次开发，复用登录、部门权限、菜单和通知机制。**新增部分**包括费用工作台、预算预占、票据去重、两级审批、对账与月结。演示使用虚构数据，入账仅更新内部台账，不涉及真实付款或发票验真。

[费用工作台](docs/board.png) · [财务复核](docs/review.png) · [月末对账](docs/reconciliation.png) · [移动端](docs/mobile.png) · [测试记录](docs/verification/)

## 一笔 980 元的住宿费如何入账

设部门当月预算为 30,000 元。员工提交两间夜、合计 980 元的住宿费，超过演示规则的参考总额 900 元。系统提示审批人核实超出部分并记录意见。

| 操作 | 可用预算 | 审批占用 | 已入账 |
| --- | ---: | ---: | ---: |
| 提交前 | ¥13,807.40 | ¥4,608.10 | ¥11,584.50 |
| 员工提交 | ¥12,827.40 | ¥5,588.10 | ¥11,584.50 |
| 经理初审通过 | ¥12,827.40 | ¥5,588.10 | ¥11,584.50 |
| 财务复核通过 | ¥12,827.40 | ¥4,608.10 | ¥12,564.50 |

每一步都满足 **可用预算 + 审批占用 + 已入账 = 月度预算**。财务复核只把 980 元从占用转到支出，因此可用预算保持不变。

<details>
<summary>查看费用工作台与对账截图</summary>

![费用工作台的部门可用预算、支出结构和审批列表](docs/board.png)

![月末核对预算余额、流水及报销单](docs/reconciliation.png)

</details>

## 并发、重试与月结

| 业务风险 | 处理方式 |
| --- | --- |
| 多人同时报销导致预算超支 | 在一条条件更新中检查账期和余额并预占预算。创建单据、变更额度、记录流水共用一个 Spring JDBC 事务，任一步失败则整体回滚。 |
| 用户因网络中断重复点击提交 | 申请人编号和请求标识组成联合唯一键。相同内容重试返回原单，相同标识对应不同内容时拒绝请求。 |
| 同一张票据换个格式再次报销 | 统一票号的大小写、空格和连字符，再对有效票号设置唯一约束。撤回或驳回时释放票号，保留历史记录。 |
| 两位财务人员同时复核 | 锁定报销单，核对当前状态、操作者和部门权限。申请人、初审人和复核人必须是三个人。 |
| 补录费用与月结同时发生 | 结账时锁定对应的部门月度预算行，复查预算、单据和流水汇总。只允许已结束、没有在审单据且账目一致的月份关账。 |

金额由 `BigDecimal` 转换为整数分后存入 `BIGINT`。当前按人民币、部门自然月和一单一票处理。汇总对账无法识别所有金额相互抵销的差错，正式审计还需逐笔核查。

## 本地演示

准备 Python 3.9+、JDK 17 或 21、Node.js 20+ 和 npm 10+。在项目根目录构建演示包，首次运行需联网下载依赖。

```bash
python demo/rebuild.py
cd demo/target/FinFlow-Demo
```

Windows 双击 `start.bat`，macOS 或 Linux 运行 `sh start.sh`，打开 [本地工作台](http://127.0.0.1:18620/)。

1. 切换到员工，提交一笔合计 980 元、两间夜的住宿费，记下模拟票号。
2. 切换到部门经理，核对 80 元超标提示并填写初审意见。
3. 切换到财务，复核入账，在对账页核对上述三项金额。
4. 用相同票号再次申请，检查重复报销是否被拒绝。

演示版通过角色切换模拟用户，使用 H2 内存数据库，重启后重置数据。仅供本机演示，请勿对外开放。完整集成版使用 Spring Boot、Spring Security、Spring JDBC、MySQL 或 MariaDB、Redis 和 Vue 3。详见[集成与运行指南](FinFlow使用说明.md)。初始化 SQL 包含删表语句，**仅在全新的空白开发库执行**。

## 如何验证

同一批 **17 个数据库业务场景**分别在 [H2](docs/verification/h2.txt) 和 [MariaDB / InnoDB](docs/verification/maria.txt) 上通过。下表列出其中几项，反映这些输入下的账务结果，不代表生产吞吐量。

| 验证场景 | 观察结果 |
| --- | --- |
| 1,000 元预算，20 笔各 100 元的请求并发提交 | 10 笔成功，合计占用 1,000 元 |
| 相同请求并发提交 12 次 | 返回同一单号，只占用一次预算 |
| 同一张单据并发复核 10 次 | 只产生 1 笔入账流水 |
| 强制写流水失败 | 报销单与预算变动一并回滚 |
| 人工引入 0.01 元对账差额 | 识别异常并阻止月结 |

从仓库根目录执行以下命令可以复跑 H2 测试。需要已安装 Maven 与 JDK。MariaDB 的历史复测使用独立测试库。

```bash
cd eladmin
mvn -pl eladmin-system -am -DskipTests=false -Dtest=FinFlowTest -Dsurefire.failIfNoSpecifiedTests=false test
```

## 源码与归属

- [业务服务、接口与费用规则](eladmin/eladmin-system/src/main/java/vip/eladmin/system/finflow/) · [数据库测试](eladmin/eladmin-system/src/test/java/vip/eladmin/system/finflow/FinFlowTest.java)
- [Vue 工作台](eladmin-web/src/views/finflow/Workspace.vue) · [建表脚本](sql/finflow.sql) · [菜单权限](sql/finflow-menu.sql)
- [ELADMIN 上游说明与鸣谢](ELADMIN.md) · [Apache 2.0 许可证](LICENSE) · [前端许可证](eladmin-web/LICENSE)

本仓库保留上游版权和许可证。除独立的 FinFlow 模块外，还扩展了 ELADMIN 的 WebSocket 消息类型、前端通知组件和 H2 测试依赖。上游开发环境中的示例配置仅供本地使用，部署前需独立配置凭据和密钥。
