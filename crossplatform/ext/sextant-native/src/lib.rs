//! Storage for standalone NSH targets. The Android host uses the existing Room
//! repository instead. Both accept the same small set of mutation commands.
use nsh_core::prelude::*;
use rusqlite::{Connection, OptionalExtension, Transaction, params};
use serde_json::{Value, json};
use std::sync::{Arc, Mutex};

mod backup;
mod defaults;
#[cfg(test)]
mod tests;

type Result<T> = std::result::Result<T, Error>;

#[derive(Debug)]
enum Error {
    Database(rusqlite::Error),
    Invalid(&'static str),
}
impl From<rusqlite::Error> for Error {
    fn from(e: rusqlite::Error) -> Self {
        Self::Database(e)
    }
}
impl From<serde_json::Error> for Error {
    fn from(_: serde_json::Error) -> Self {
        Self::Invalid("无法识别账本数据")
    }
}
impl Error {
    fn message(self) -> String {
        match self {
            Self::Invalid(s) => s.to_owned(),
            Self::Database(rusqlite::Error::QueryReturnedNoRows) => "记录已不存在".into(),
            Self::Database(_) => "账本读写失败，请重试".into(),
        }
    }
}

#[native_module("sextant-native")]
fn native(registry: &mut Registry) {
    registry.class::<Ledger>();
}

/// A local ledger. All mutations and backup operations share a single SQLite connection.
#[class]
pub struct Ledger {
    directory: Option<std::path::PathBuf>,
    memory: bool,
    connection: Arc<Mutex<Option<Store>>>,
}

#[class]
impl Ledger {
    /// Use a private in-memory ledger for tests, or the current app's data directory.
    pub fn new(memory: bool) -> Self {
        Self {
            directory: nsh_core::data_dir(),
            memory,
            connection: Arc::default(),
        }
    }

    /// Names, paths and SQL are fixed by the extension. A failed disk open
    /// never falls back to the test database.
    pub async fn request(
        this: Instance<Self>,
        command: String,
    ) -> std::result::Result<String, String> {
        let (dir, memory, connection) =
            this.with(|db| (db.directory.clone(), db.memory, db.connection.clone()));
        blocking(move || {
            let mut guard = connection.lock().map_err(|_| "账本连接中断")?;
            let store = match guard.as_mut() {
                Some(store) => store,
                None => {
                    let opened = if memory {
                        Connection::open_in_memory()
                    } else {
                        let dir = dir.ok_or("无法获取账本目录")?;
                        std::fs::create_dir_all(&dir).map_err(|_| "无法创建账本目录")?;
                        Connection::open(dir.join("ledger.sqlite"))
                    };
                    guard.insert(
                        Store::new(opened.map_err(|_| "无法打开账本")?).map_err(Error::message)?,
                    )
                }
            };
            store.request(&command).map_err(Error::message)
        })
        .await
        .map_err(|_| "账本任务中断".to_owned())?
    }
}

struct Store {
    db: Connection,
    deleted: Option<Value>,
    preview: Option<Value>,
}

impl Store {
    fn new(mut db: Connection) -> Result<Self> {
        let tx = db.transaction()?;
        let version = tx.pragma_query_value(None, "user_version", |row| row.get::<_, i64>(0))?;
        if version == 0 {
            tx.execute_batch(include_str!("schema.sql"))?;
        }
        match version {
            0 | 1 => {
                tx.execute_batch(include_str!("upgrade.sql"))?;
                defaults::seed(&tx)?;
            }
            2 => (),
            _ => return Err(Error::Invalid("请升级六分仪后再打开此账本")),
        }
        tx.commit()?;
        Ok(Self {
            db,
            deleted: None,
            preview: None,
        })
    }

    fn request(&mut self, input: &str) -> Result<String> {
        let args: Value = serde_json::from_str(input)?;
        let tx = self.db.transaction()?;
        let mut deleted = None;
        let mut answer = Value::Null;
        let op = string(&args, "op")?;
        match op {
            "read" | "export" => {
                answer = backup::snapshot(&tx)?;
            }
            "inspect" => {
                self.preview = None;
                let book = backup::validate(&args["book"])?;
                answer = backup::summary(&book);
                self.preview = Some(book);
            }
            "discard" => self.preview = None,
            "confirm" => {
                let book = self
                    .preview
                    .as_ref()
                    .ok_or(Error::Invalid("请重新选择备份"))?;
                backup::replace(&tx, book)?;
            }
            "delete" => {
                let id = string(&args, "id")?;
                let row = find(&tx, "transactions", id)?;
                check_version(&row, &args["expected"])?;
                remove(&tx, "transactions", id)?;
                deleted = Some(row);
            }
            "restore" => {
                let row = self
                    .deleted
                    .as_ref()
                    .filter(|r| r["id"] == args["id"])
                    .ok_or(Error::Invalid("无法撤销这次删除"))?;
                insert(&tx, "transactions", string(row, "id")?, row)?;
            }
            _ => mutate(&tx, op, &args)?,
        }
        tx.commit()?;
        if !matches!(op, "read" | "export" | "inspect" | "discard") {
            self.deleted = deleted;
            self.preview = None;
        }
        Ok(answer.to_string())
    }
}

fn string<'a>(item: &'a Value, key: &str) -> Result<&'a str> {
    item[key].as_str().ok_or(Error::Invalid("缺少必要字段"))
}
fn flag(item: &Value, key: &str) -> Result<bool> {
    item[key].as_bool().ok_or(Error::Invalid("状态无效"))
}
fn insert(tx: &Transaction<'_>, collection: &str, id: &str, body: &Value) -> Result<()> {
    tx.execute(
        "INSERT INTO records(collection,id,body) VALUES(?,?,?)",
        params![collection, id, body.to_string()],
    )?;
    Ok(())
}
fn find(tx: &Transaction<'_>, collection: &str, id: &str) -> Result<Value> {
    let body: String = tx.query_row(
        "SELECT body FROM records WHERE collection=? AND id=?",
        params![collection, id],
        |row| row.get(0),
    )?;
    Ok(serde_json::from_str(&body)?)
}
fn put(tx: &Transaction<'_>, collection: &str, id: &str, body: &Value) -> Result<()> {
    tx.execute(
        "INSERT INTO records(collection,id,body) VALUES(?,?,?)
        ON CONFLICT(collection,id) DO UPDATE SET body=excluded.body",
        params![collection, id, body.to_string()],
    )?;
    Ok(())
}
fn remove(tx: &Transaction<'_>, collection: &str, id: &str) -> Result<()> {
    if tx.execute(
        "DELETE FROM records WHERE collection=? AND id=?",
        params![collection, id],
    )? != 1
    {
        return Err(Error::Invalid("记录已不存在"));
    }
    Ok(())
}
fn setting(tx: &Transaction<'_>, key: &str, value: &str) -> Result<()> {
    put(tx, "settings", key, &json!({"key":key,"value":value}))
}
fn check_version(row: &Value, expected: &Value) -> Result<()> {
    if expected.as_i64().is_none() || row["updatedAt"] != *expected {
        return Err(Error::Invalid("这笔记录已被修改，请刷新后重试"));
    }
    Ok(())
}
fn collection(args: &Value) -> Result<&'static str> {
    match string(args, "collection")? {
        "category" => Ok("categories"),
        "payment" => Ok("paymentMethods"),
        "plan" => Ok("recurringExpenses"),
        "merchant" => Ok("merchantCategoryRules"),
        _ => Err(Error::Invalid("未知项目")),
    }
}
fn check_links(tx: &Transaction<'_>, item: &Value, kind: &str) -> Result<()> {
    if let Some(id) = item["categoryId"].as_str() {
        let c = find(tx, "categories", id)?;
        if c["type"] != kind {
            return Err(Error::Invalid("分类类型不匹配"));
        }
    }
    if let Some(id) = item["paymentMethodId"].as_str() {
        find(tx, "paymentMethods", id)?;
    }
    Ok(())
}
fn mutate(tx: &Transaction<'_>, op: &str, args: &Value) -> Result<()> {
    match op {
        "add" | "edit" => {
            let mut item = args["entry"].clone();
            let id = string(&item, "id")?.to_owned();
            let kind = string(&item, "type")?;
            backup::check("transactions", &item)?;
            if !matches!(item["amountCents"].as_i64(), Some(1..=99_999_999_999)) {
                return Err(Error::Invalid("请输入有效金额"));
            }
            check_links(tx, &item, kind)?;
            item["description"] = json!(string(&item, "description")?.trim());
            if op == "add" {
                if item["entryOrigin"] != "manual" {
                    return Err(Error::Invalid("来源无效"));
                }
                insert(tx, "transactions", &id, &item)?;
                setting(
                    tx,
                    "last_payment_method_id",
                    item["paymentMethodId"].as_str().unwrap_or(""),
                )?;
            } else {
                let previous = find(tx, "transactions", &id)?;
                check_version(&previous, &item["updatedAt"])?;
                for key in [
                    "entryOrigin",
                    "automationKind",
                    "merchantName",
                    "createdAt",
                    "isUserEdited",
                ] {
                    item[key] = previous[key].clone();
                }
                if item["entryOrigin"] != "manual" {
                    item["isUserEdited"] = json!(true);
                }
                item["updatedAt"] =
                    json!(now().max(previous["updatedAt"].as_i64().unwrap_or(0) + 1));
                put(tx, "transactions", &id, &item)?;
                if args["remember"] == true {
                    if item["type"] != "expense" || item["automationKind"] != "purchase" {
                        return Err(Error::Invalid("仅消费记录可记住商户分类"));
                    }
                    let name = string(&item, "merchantName")?;
                    let key = backup::merchant_key(name);
                    put(
                        tx,
                        "merchantCategoryRules",
                        &key,
                        &json!({
                            "merchantKey":key, "merchantName":name, "categoryId":string(&item,"categoryId")?
                        }),
                    )?;
                }
            }
        }
        "budget" => {
            let item = &args["rule"];
            let key = backup::check("budgetRules", item)?;
            let id = string(item, "categoryId")?;
            if !id.is_empty() {
                let c = find(tx, "categories", id)?;
                if c["type"] != "expense"
                    || c["isActive"] != true
                    || (c["includeInSpending"] != true && item["amountCents"] != 0)
                {
                    return Err(Error::Invalid("预算分类无效"));
                }
            }
            if !flag(item, "onlyThisMonth")? {
                let once = json!([id, item["startMonth"], 1]).to_string();
                tx.execute(
                    "DELETE FROM records WHERE collection='budgetRules' AND id=?",
                    [once],
                )?;
            }
            put(tx, "budgetRules", &key, item)?;
        }
        "payment" | "category" | "plan" => {
            let group = collection(&json!({"collection":op}))?;
            let item = &args["item"];
            let id = backup::check(group, item)?;
            if op == "plan" {
                check_links(tx, item, "expense")?;
            } else if op == "category" {
                if let Some(parent) = item["parentCategoryId"].as_str() {
                    let root = find(tx, group, parent)?;
                    let children: bool = tx.query_row("SELECT EXISTS(SELECT 1 FROM records WHERE collection='categories' AND body->>'parentCategoryId'=?)",[&id],|r|r.get(0))?;
                    if parent == id
                        || !root["parentCategoryId"].is_null()
                        || root["type"] != item["type"]
                        || children
                    {
                        return Err(Error::Invalid("分类层级无效"));
                    }
                }
            } else if tx
                .query_row(
                    "SELECT 1 FROM records WHERE collection='paymentMethods' AND id!=?
                AND body->>'name'=? COLLATE NOCASE",
                    params![id, string(item, "name")?],
                    |_| Ok(()),
                )
                .optional()?
                .is_some()
            {
                return Err(Error::Invalid("该来源已存在"));
            }
            if flag(args, "create")? {
                insert(tx, group, &id, item)?;
            } else {
                let old = find(tx, group, &id)?;
                if old["isBuiltIn"] != item["isBuiltIn"] || old["type"] != item["type"] {
                    return Err(Error::Invalid("项目类型已变更"));
                }
                put(tx, group, &id, item)?;
            }
        }
        "active" => {
            let group = collection(args)?;
            let id = string(args, "id")?;
            let active = flag(args, "active")?;
            if group == "merchantCategoryRules" {
                return Err(Error::Invalid("未知项目"));
            }
            let mut item = find(tx, group, id)?;
            item["isActive"] = json!(active);
            put(tx, group, id, &item)?;
            if group == "categories" {
                tx.execute(
                    "UPDATE records SET body=json_set(body,'$.isActive',json(?))
                    WHERE collection='categories' AND body->>'parentCategoryId'=?",
                    params![active.to_string(), id],
                )?;
            }
        }
        "remove" => {
            let group = collection(args)?;
            let id = string(args, "id")?;
            if group == "categories" {
                return Err(Error::Invalid("请停用分类"));
            }
            if group == "paymentMethods" {
                let used: bool = tx.query_row(
                    "SELECT EXISTS(SELECT 1 FROM records WHERE collection IN
                    ('transactions','recurringExpenses') AND body->>'paymentMethodId'=?)",
                    [id],
                    |r| r.get(0),
                )?;
                if used || find(tx, group, id)?["isBuiltIn"] == true {
                    return Err(Error::Invalid("内置或已使用的来源不能删除"));
                }
            }
            remove(tx, group, id)?;
        }
        "merchant" => {
            let id = string(args, "id")?;
            let mut item = find(tx, "merchantCategoryRules", id)?;
            check_links(tx, args, "expense")?;
            item["categoryId"] = json!(string(args, "categoryId")?);
            put(tx, "merchantCategoryRules", id, &item)?;
        }
        "theme" => {
            let name = string(args, "theme")?;
            if !matches!(name, "light" | "dark" | "system" | "dynamic") {
                return Err(Error::Invalid("主题无效"));
            }
            setting(tx, "theme_preference", name)?;
        }
        _ => return Err(Error::Invalid("未知账本操作")),
    }
    Ok(())
}

fn now() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as i64
}
