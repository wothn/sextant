-- v1 stored only the five fields of a quick entry and total budget rules.
-- Use one row per entity, preserving the keys of the Android backup format.
CREATE TABLE records (
  collection TEXT NOT NULL CHECK (collection IN ('categories','paymentMethods','transactions',
     'budgetRules','recurringExpenses','merchantCategoryRules','settings','budgets')),
  id TEXT NOT NULL CHECK (length(id) > 0),
  body TEXT NOT NULL CHECK (json_valid(body) AND json_type(body) = 'object'),
  PRIMARY KEY (collection, id)
) STRICT;
INSERT INTO records
  SELECT 'transactions', id, json_object('id',id,'type',kind,'amountCents',cents,'description',note,
    'transactionDate',time,'createdAt',time,'updatedAt',time,'categoryId',NULL,'paymentMethodId',NULL,
    'isUserEdited',json('false'),'merchantName',NULL,'entryOrigin','manual','automationKind',NULL)
  FROM entries;
INSERT INTO records
  SELECT 'budgetRules',json_array('',start,once),json_object('categoryId','','startMonth',start,
    'onlyThisMonth',json(CASE once WHEN 1 THEN 'true' ELSE 'false' END),'amountCents',cents)
  FROM budgets;
DROP TABLE entries;
DROP TABLE budgets;
PRAGMA user_version = 2;
