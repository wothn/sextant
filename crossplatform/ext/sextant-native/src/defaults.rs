use super::{Result, insert};
use rusqlite::Transaction;
use serde_json::json;

// Localized seed data mirrors SextantDatabase's built-in choices. IDs need be
// stable only inside one ledger. Restoring a backup retains its original IDs.
pub(super) fn seed(tx: &Transaction<'_>) -> Result<()> {
    let groups: &[(&str, bool, &str)] = &[
        ("expense", true, "餐饮 日常用餐 奶茶咖啡 零食水果 聚餐"),
        (
            "expense",
            true,
            "交通 公交地铁 打车 油费充电 停车过路 火车机票",
        ),
        ("expense", true, "购物 日用品 服饰鞋包 数码家电 美妆个护"),
        ("expense", true, "住房 房租 水电燃气 物业维修 家居家装"),
        (
            "expense",
            true,
            "生活服务 通讯网络 医疗药品 理发护理 快递洗衣",
        ),
        (
            "expense",
            true,
            "娱乐休闲 电影演出 游戏消费 影音会员 运动健身 旅行",
        ),
        ("expense", true, "学习成长 课程培训 书籍资料 考试证书"),
        ("expense", true, "人情往来 红包礼金 请客 送礼 家庭支出"),
        ("income", true, "工资 基本工资 奖金补贴 报销"),
        ("income", true, "兼职 副业 项目收入"),
        ("income", true, "投资收益 利息 分红 基金股票"),
        ("income", true, "其他收入 礼金红包 退款返现"),
        ("expense", false, "投资 基金 股票 养老金"),
        ("expense", false, "储蓄 应急金 目标储蓄"),
        ("expense", false, "还款 信用卡还款 房贷 贷款还款"),
    ];
    for (i, (kind, counts, names)) in groups.iter().enumerate() {
        for (j, name) in names.split(' ').enumerate() {
            let id = format!("c{i}-{j}");
            insert(
                tx,
                "categories",
                &id,
                &json!({
                    "id":id, "name":name, "type":kind, "includeInSpending":counts,
                    "parentCategoryId":(j != 0).then(|| format!("c{i}-0")),
                    "color":-986896, "isActive":true, "isBuiltIn":true, "createdAt":i*10+j
                }),
            )?;
        }
    }
    for (i, name) in ["银行卡", "微信", "支付宝", "现金"].iter().enumerate() {
        let id = format!("p{i}");
        insert(
            tx,
            "paymentMethods",
            &id,
            &json!({
                "id":id,"name":name,"color":-986896,"isActive":true,"isBuiltIn":true,"createdAt":i
            }),
        )?;
    }
    Ok(())
}
