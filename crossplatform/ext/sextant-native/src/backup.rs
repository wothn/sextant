use super::*;
use std::collections::{HashMap, HashSet};

const COLLECTIONS: [&str; 8] = [
    "categories",
    "paymentMethods",
    "transactions",
    "budgetRules",
    "recurringExpenses",
    "settings",
    "merchantCategoryRules",
    "budgets",
];
const BAD: Error = Error::Invalid("备份中的字段或引用无效");
const SAFE: i64 = 9_007_199_254_740_991;

pub(super) fn snapshot(tx: &Transaction<'_>) -> Result<Value> {
    let mut book =
        json!({"format":"sextant-backup","version":5,"databaseVersion":16,"exportedAt":now()});
    let mut stmt = tx.prepare("SELECT body FROM records WHERE collection=? ORDER BY rowid")?;
    for collection in COLLECTIONS {
        let mut rows = vec![];
        for result in stmt.query_map([collection], |row| row.get::<_, String>(0))? {
            rows.push(serde_json::from_str::<Value>(&result?)?);
        }
        book[collection] = Value::Array(rows);
    }
    Ok(book)
}

fn integer(item: &Value, key: &str) -> Result<i64> {
    item[key]
        .as_i64()
        .filter(|n| (-SAFE..=SAFE).contains(n))
        .ok_or(BAD)
}
fn have(value: bool) -> Result<()> {
    if value { Ok(()) } else { Err(BAD) }
}
pub(super) fn merchant_key(name: &str) -> String {
    name.chars()
        .filter(|c| !c.is_whitespace())
        .collect::<String>()
        .replace('（', "(")
        .replace('）', ")")
        .to_lowercase()
}
pub(super) fn check(group: &str, item: &Value) -> Result<String> {
    let key = match group {
        "budgetRules" => {
            let cat = string(item, "categoryId")?;
            let month = integer(item, "startMonth")?;
            let once = flag(item, "onlyThisMonth")?;
            have(integer(item, "amountCents")? >= 0)?;
            return Ok(json!([cat, month, i32::from(once)]).to_string());
        }
        "merchantCategoryRules" => {
            let key = string(item, "merchantKey")?;
            have(key == merchant_key(string(item, "merchantName")?))?;
            string(item, "categoryId")?;
            key
        }
        "settings" => {
            let key = string(item, "key")?;
            have(!key.starts_with("automation_") && !key.starts_with("agent_operation_"))?;
            string(item, "value")?;
            key
        }
        _ => string(item, "id")?,
    };
    have(!key.trim().is_empty())?;
    if matches!(group, "categories" | "paymentMethods" | "recurringExpenses") {
        have(!string(item, "name")?.trim().is_empty())?;
        flag(item, "isActive")?;
        integer(item, "createdAt")?;
    }
    if matches!(group, "categories" | "paymentMethods") {
        flag(item, "isBuiltIn")?;
        integer(item, "color")?;
    }
    if matches!(group, "recurringExpenses" | "transactions" | "budgets") {
        integer(item, "updatedAt").or_else(|e| if group == "budgets" { Ok(0) } else { Err(e) })?;
        have(integer(item, "amountCents")? >= 0)?;
    }
    match group {
        "categories" => {
            have(matches!(string(item, "type")?, "income" | "expense"))?;
            flag(item, "includeInSpending")?;
        }
        "transactions" => {
            have(matches!(
                string(item, "type")?,
                "income" | "expense" | "transfer"
            ))?;
            have(matches!(
                string(item, "entryOrigin")?,
                "manual" | "notification" | "accessibility"
            ))?;
            have(
                item["automationKind"].is_null()
                    || matches!(
                        string(item, "automationKind")?,
                        "purchase"
                            | "refund"
                            | "receipt"
                            | "transfer_in"
                            | "transfer_out"
                            | "recharge"
                            | "repayment"
                            | "red_packet"
                            | "withdrawal"
                            | "other"
                    ),
            )?;
            integer(item, "transactionDate")?;
            integer(item, "createdAt")?;
            string(item, "description")?;
            flag(item, "isUserEdited")?;
            have(item["merchantName"].is_null() || item["merchantName"].is_string())?;
        }
        "recurringExpenses" => {
            have(integer(item, "amountCents")? > 0 && integer(item, "anchorDate")? > 0)?;
            string(item, "note")?;
            if !item["endedAt"].is_null() {
                integer(item, "endedAt")?;
            }
            match string(item, "cycle")? {
                "custom_days" => {
                    have((1..=i32::MAX as i64).contains(&integer(item, "customDays")?))?
                }
                "weekly" | "monthly" | "quarterly" | "semiannual" | "yearly" => {
                    have(item["customDays"].is_null())?
                }
                _ => return Err(BAD),
            }
        }
        "budgets" => {
            string(item, "categoryId")?;
            have(!string(item, "period")?.trim().is_empty())?;
            integer(item, "startDate")?;
            have(item["alertThreshold"].as_f64().is_some_and(|n| n >= 0.0))?;
            flag(item, "isActive")?;
        }
        _ => (),
    }
    Ok(key.to_owned())
}

pub(super) fn validate(data: &Value) -> Result<Value> {
    let mut book = data.clone();
    if book["format"] != "sextant-backup"
        || !matches!(book["version"].as_i64(), Some(1..=5))
        || !matches!(book["databaseVersion"].as_i64(), Some(15..=16))
    {
        return Err(Error::Invalid(
            "请选择当前版本的六分仪备份，旧备份请在 Android 版恢复后重新导出",
        ));
    }
    integer(&book, "exportedAt")?;
    let mut ids = HashMap::new();
    for group in COLLECTIONS {
        if book.get(group).is_none() {
            book[group] = json!([]);
        }
        let mut keys = HashSet::new();
        for item in book[group].as_array_mut().ok_or(BAD)? {
            have(item.is_object())?;
            let defaults = match group {
                "transactions" => {
                    json!({"entryOrigin":"manual","automationKind":null,"merchantName":null,
                    "isUserEdited":false,"categoryId":null,"paymentMethodId":null})
                }
                "categories" => json!({"parentCategoryId":null}),
                "recurringExpenses" => {
                    json!({"note":"","endedAt":null,"categoryId":null,"paymentMethodId":null,"customDays":null})
                }
                _ => json!({}),
            };
            for (k, v) in defaults.as_object().unwrap() {
                if item.get(k).is_none() {
                    item[k] = v.clone();
                }
            }
            have(keys.insert(check(group, item)?))?;
        }
        ids.insert(group, keys);
    }
    for group in [
        "transactions",
        "budgets",
        "merchantCategoryRules",
        "budgetRules",
        "recurringExpenses",
    ] {
        for row in book[group].as_array().ok_or(BAD)? {
            if !row["categoryId"].is_null() {
                let id = string(row, "categoryId")?;
                have((id.is_empty() && group == "budgetRules") || ids["categories"].contains(id))?;
            }
            if !row["paymentMethodId"].is_null() {
                have(ids["paymentMethods"].contains(string(row, "paymentMethodId")?))?;
            }
        }
    }
    let mut parents = HashMap::new();
    for c in book["categories"].as_array().ok_or(BAD)? {
        if !c["parentCategoryId"].is_null() {
            let id = string(c, "parentCategoryId")?;
            have(ids["categories"].contains(id))?;
            parents.insert(string(c, "id")?, id);
        }
    }
    let mut done = HashSet::new();
    for first in parents.keys() {
        let mut path = HashSet::new();
        let mut id = *first;
        while !done.contains(id) {
            have(path.insert(id))?;
            match parents.get(id) {
                Some(next) => id = *next,
                None => break,
            }
        }
        done.extend(path);
    }
    Ok(book)
}

pub(super) fn replace(tx: &Transaction<'_>, book: &Value) -> Result<()> {
    tx.execute("DELETE FROM records", [])?;
    for group in COLLECTIONS {
        for row in book[group].as_array().ok_or(BAD)? {
            insert(tx, group, &check(group, row)?, row)?;
        }
    }
    Ok(())
}

pub(super) fn summary(book: &Value) -> Value {
    let count = |name: &str| book[name].as_array().map_or(0, Vec::len);
    json!({"exportedAt":book["exportedAt"], "categoryCount":count("categories"),
        "paymentMethodCount":count("paymentMethods"),"transactionCount":count("transactions"),
        "recurringExpenseCount":count("recurringExpenses"),"budgetCount":count("budgetRules")})
}
