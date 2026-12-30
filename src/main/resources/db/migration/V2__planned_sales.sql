-- A sale planned by the pre-open check rests as a PENDING decision until the first regular-session price.
ALTER TABLE trade_decision ADD COLUMN sell_fraction NUMERIC(10, 6);
