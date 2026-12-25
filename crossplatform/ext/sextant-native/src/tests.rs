use super::*;

fn entry() -> Value {
    json!({"op":"add","entry":{"id":"lunch","type":"expense","amountCents":1234,
        "description":"  午餐  ","transactionDate":19, "createdAt":20,"updatedAt":20,
        "categoryId":"c0-1","paymentMethodId":"p1","entryOrigin":"manual","automationKind":null,
        "merchantName":null,"isUserEdited":false}})
}
fn memory() -> Store {
    Store::new(Connection::open_in_memory().unwrap()).unwrap()
}
fn read(store: &mut Store) -> Value {
    serde_json::from_str(&store.request(r#"{"op":"read"}"#).unwrap()).unwrap()
}
fn run(store: &mut Store, command: Value) {
    store.request(&command.to_string()).unwrap();
}
fn rejects(store: &mut Store, command: Value) {
    assert!(store.request(&command.to_string()).is_err());
}

#[test]
fn persists_after_reopen_and_protects_concurrent_edits() {
    let path = std::env::temp_dir().join(format!(
        "sextant-test-{}-{}.sqlite",
        std::process::id(),
        now()
    ));
    std::fs::File::create_new(&path).unwrap();
    {
        let mut store = Store::new(Connection::open(&path).unwrap()).unwrap();
        run(&mut store, entry());
        rejects(&mut store, entry());
        rejects(
            &mut store,
            json!({"op":"delete","id":"lunch","expected":11}),
        );
    }
    {
        let mut store = Store::new(Connection::open(&path).unwrap()).unwrap();
        let rows = read(&mut store)["transactions"].clone();
        assert_eq!(rows.as_array().unwrap().len(), 1);
        assert_eq!(rows[0]["description"], "午餐");
        let mut edit = entry();
        edit["op"] = json!("edit");
        edit["entry"]["amountCents"] = json!(222);
        run(&mut store, edit.clone());
        rejects(&mut store, edit);
        let row = read(&mut store)["transactions"][0].clone();
        assert_eq!(row["amountCents"], 222);
        run(
            &mut store,
            json!({"op":"delete","id":"lunch","expected":row["updatedAt"]}),
        );
        assert!(
            read(&mut store)["transactions"]
                .as_array()
                .unwrap()
                .is_empty()
        );
        run(&mut store, json!({"op":"restore","id":"lunch"}));
        assert_eq!(read(&mut store)["transactions"][0], row);
    }
    std::fs::remove_file(path).unwrap();
}

#[test]
fn upgrades_v1_and_rejects_future_versions() {
    let db = Connection::open_in_memory().unwrap();
    db.execute_batch(include_str!("schema.sql")).unwrap();
    db.execute_batch(
        "INSERT INTO entries VALUES('a','income',23,'奖金',19);
        INSERT INTO budgets VALUES(10,0,111),(10,1,222);",
    )
    .unwrap();
    let mut store = Store::new(db).unwrap();
    let book = read(&mut store);
    assert_eq!(book["transactions"][0]["amountCents"], 23);
    assert_eq!(book["transactions"][0]["type"], "income");
    assert_eq!(book["budgetRules"].as_array().unwrap().len(), 2);
    let budget = |cents| json!({"op":"budget","rule":{"categoryId":"","startMonth":10,"onlyThisMonth":false,"amountCents":cents}});
    rejects(&mut store, budget(-1));
    assert_eq!(read(&mut store)["budgetRules"], book["budgetRules"]);
    run(&mut store, budget(0));
    assert_eq!(read(&mut store)["budgetRules"].as_array().unwrap().len(), 1);
    store.db.pragma_update(None, "user_version", 3).unwrap();
    assert!(Store::new(store.db).is_err());
}

#[test]
fn android_v5_round_trip_preserves_automatic_kinds_and_linked_records() {
    let mut store = memory();
    let book: Value =
        serde_json::from_str(include_str!("../../../tests/fixtures/sextant-v5.json")).unwrap();
    run(&mut store, json!({"op":"inspect", "book":book}));
    run(&mut store, json!({"op":"confirm"}));
    let mut exported: Value =
        serde_json::from_str(&store.request(r#"{"op":"export"}"#).unwrap()).unwrap();
    exported["exportedAt"] = book["exportedAt"].clone();
    assert_eq!(exported, book);
}

#[test]
fn backup_preview_is_read_only_and_invalid_input_clears_it() {
    let mut store = memory();
    let empty = read(&mut store);
    run(&mut store, entry());
    let book = read(&mut store);
    let preview = |data: &Value| json!({"op":"inspect","book":data});
    let confirm = json!({"op":"confirm"});
    run(&mut store, preview(&empty));
    assert_eq!(read(&mut store)["transactions"], book["transactions"]);
    let mut cycle = book.clone();
    cycle["categories"][0]["parentCategoryId"] = json!("c0-1");
    rejects(&mut store, preview(&cycle));
    rejects(&mut store, confirm.clone());
    let mut bad = book.clone();
    bad["transactions"][0]["paymentMethodId"] = json!("missing");
    rejects(&mut store, preview(&bad));
    bad["transactions"] = json!([]);
    bad["settings"] = json!([{"key":"automation_enabled","value":"1"}]);
    rejects(&mut store, preview(&bad));
    bad["settings"] = json!([{"key":"agent_operation_123","value":"1"}]);
    rejects(&mut store, preview(&bad));
    run(&mut store, preview(&empty));
    run(&mut store, confirm.clone());
    assert_eq!(read(&mut store)["transactions"], json!([]));
    run(&mut store, preview(&book));
    run(&mut store, confirm);
    assert_eq!(read(&mut store)["transactions"], book["transactions"]);
}

#[test]
fn checks_links_and_rolls_back_failed_commands() {
    let mut store = memory();
    let mut bad = entry();
    bad["entry"]["amountCents"] = json!(0);
    rejects(&mut store, bad);
    run(&mut store, entry());
    let mut edit = entry();
    edit["op"] = json!("edit");
    edit["remember"] = json!(true);
    edit["entry"]["amountCents"] = json!(987);
    rejects(&mut store, edit);
    assert_eq!(read(&mut store)["transactions"][0]["amountCents"], 1234);
    rejects(
        &mut store,
        json!({"op":"remove","collection":"payment","id":"p1"}),
    );
    run(
        &mut store,
        json!({"op":"active","collection":"category","id":"c0-0","active":false}),
    );
    assert_eq!(read(&mut store)["categories"][1]["isActive"], false);
}
