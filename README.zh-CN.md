# BillFlow · 共享住宿账单与支付系统

Java 17 + PostgreSQL 实现，表结构来自小组 ER 模型（ISYS2120 数据库设计作业 Part A），
程序把 Part C 的四个场景做成了可运行的查询。

> **小组项目。** ER 模型与业务规则由全组共同讨论确定；本仓库把这套模型落成可运行的程序。

## 目录

- [做什么](#做什么)
- [快速开始](#快速开始)
- [目录结构](#目录结构)
- [数据模型](#数据模型)
- [四个场景](#四个场景)
- [演示数据里的边界情况](#演示数据里的边界情况)
- [没有在数据库层强制的约束](#没有在数据库层强制的约束)
- [小组分工](#小组分工)

## 做什么

- **分摊账单**：每个费用类目要么均摊（`EQUAL`），要么按住户的 `responsibility_fraction` 比例分摊（`PROPORTIONAL`）；用的是**账单签发日**的住户，不是今天的住户。
- **处理边角情况**：签发日没有住户 → 整单由房东承担；房东自住的房子，房东不向自己收租。
- **税**：每条账单条目带 `tax_rate`（免税或 10%），程序汇总计税基数与税额。
- **生命周期**：支付、催缴、退款都挂在账单上，结清与否由净额和已收比对得出。
- **退款**：按原始分摊比例退给当时被收费的人，并区分"应退"和"已退"。

## 快速开始

需要 JDK 17+ 与 PostgreSQL 12+。

```bat
createdb billflow
:: 改 db.properties（可从 db.properties.example 复制）
build.bat
run.bat --init      :: 建表 + 灌演示数据
run.bat --demo      :: 直接看四个场景
run.bat             :: 进菜单
```

仓库自带一个独立演示库：`db-start.bat` 会在 **55432** 端口启动一个单独的 PostgreSQL 实例，
不影响你已有的 5432 服务；`db-stop.bat` 关闭。此时 `db.properties` 用
`jdbc:postgresql://127.0.0.1:55432/billflow`、空密码。

JDBC 驱动已放在 `lib/`，clone 下来即可运行。

## 目录结构

```
billflow/
├─ src/billflow/       Db / Scenarios / Main
├─ sql/schema.sql      12 张表的 DDL
├─ sql/seed.sql        演示数据（日期相对 CURRENT_DATE 生成）
├─ sql/scenarios.sql   四个场景的纯 SQL 版
├─ lib/                postgresql-42.7.4.jar
├─ db.properties       连接配置（不入库，见 .example）
├─ build.bat / run.bat
└─ db-start.bat / db-stop.bat
```

## 数据模型

| ER 概念 | 关系实现 | 说明 |
|---|---|---|
| Person + Occupant / Owner / Manager | `person` + 三张单列子表 | 重叠子类：一人可同时是房东、住户、经理，共用一个 `person_id` |
| Bank account 的 "is receiving" | 部分唯一索引 `WHERE is_receiving` | 可持有多账户，但只能指定一个收款账户 |
| Accommodation ISA | `accommodation` + `stand_alone` / `apartment` | 子表共用父表主键 |
| Bill Item / Reminder | 复合主键 `(bill_id, item_number)` 等 | 弱实体，编号只在账单内唯一 |
| Refund + Is allocated | `refund` + `allocation` | 应退与已退的差额即未退金额 |

## 四个场景

| 场景 | 方法 | 关键逻辑 |
|---|---|---|
| 1 当前住户与比例 | `currentOccupants` | 按住期过滤，并检查比例是否合计 100% |
| 2 谁付、各付多少 | `billSplit` | 按签发日取住户；尾差给最后一人，保证合计等于条目金额 |
| 3 可税项与税额 | `billTax` | `SUM(amount * tax_rate)` |
| 4 支付历史与结清 | `billHistory` | 净额 = 条目 + 税 − 退款；已收 ≥ 净额即结清 |

## 演示数据里的边界情况

| 账单 | 情况 | 结果 |
|---|---|---|
| B01 | 两人按比例分摊 | 120 / 80 |
| B02 | 含税与免税混排 | 税额 30 |
| B03 | 三次付款 + 催缴 + 30 退款 | 净额 270，已收 300，结清且多收 30 |
| B04 | 房东自住交水费 | 房东付 120 |
| B05 | 空置房 | 房东全额 90 |
| B06 | 房东给自己开的租金 | 无人支付 |

## 没有在数据库层强制的约束

1. `rent` 只能出现在房东签发的账单上；
2. `manager fee` 只能出现在 apartment 的账单上。

这两条要跨"条目类别 + 房型 + 签发人"三张表判断，`CHECK` 表达不了，
与小组成员在报告里的处理一致：用文字说明，而不是硬塞进图里。

## 小组分工

ER 模型、建模决策与书面论证由全组共同完成；本仓库是这套模型对应的关系模式与实现代码。
如复用 schema 或场景查询，请注明小组来源。
