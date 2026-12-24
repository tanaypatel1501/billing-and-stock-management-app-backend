-- Extends the chatbot's per-user views for payments, purchases, suppliers and cost.
-- Same rule as V9: every view filters itself to ONE user via chatbot_uid().
-- Existing views keep their old columns; new columns are added at the end.

CREATE OR REPLACE VIEW v_bills AS
SELECT t.bill_id, t.invoice_date, t.purchaser_name, t.total_amount, t.paid,
       t.paid_amount,
       ROUND(t.total_amount - t.paid_amount, 2) AS outstanding,
       CASE WHEN t.paid_amount <= 0 THEN 'UNPAID'
            WHEN t.total_amount - t.paid_amount < 0.005 THEN 'PAID'
            ELSE 'PARTIAL' END AS payment_status
FROM (SELECT b.id             AS bill_id,
             b.invoice_date   AS invoice_date,
             b.purchaser_name AS purchaser_name,
             b.total_amount   AS total_amount,
             b.paid           AS paid,
             (SELECT COALESCE(SUM(p.amount), 0) FROM bill_payment p WHERE p.bill_id = b.id) AS paid_amount
      FROM bill b
      WHERE b.user_id = chatbot_uid()
        AND b.reverted = 0) t;

CREATE OR REPLACE VIEW v_bill_items AS
SELECT bi.bill_id               AS bill_id,
       b.invoice_date           AS invoice_date,
       b.purchaser_name         AS purchaser_name,
       b.paid                   AS paid,
       bi.snapshot_product_name AS product_name,
       bi.snapshot_packing      AS packing,
       bi.batch_no              AS batch_no,
       bi.quantity              AS quantity,
       bi.`free`                AS free_quantity,
       bi.rate                  AS rate,
       bi.amount                AS amount,
       bi.expiry_date           AS expiry_date,
       bi.snapshot_cost         AS unit_cost
FROM bill_items bi
         JOIN bill b ON b.id = bi.bill_id
WHERE b.user_id = chatbot_uid()
  AND b.reverted = 0;

CREATE OR REPLACE VIEW v_stock AS
SELECT s.id          AS stock_id,
       p.name        AS product_name,
       p.packing     AS packing,
       s.batch_no    AS batch_no,
       s.quantity    AS quantity,
       s.expiry_date AS expiry_date,
       s.mrp         AS mrp,
       s.cost_rate   AS cost_rate
FROM stock s
         JOIN product p ON p.id = s.product_id
WHERE s.user_id = chatbot_uid()
  AND s.quantity > 0;

CREATE OR REPLACE VIEW v_purchasers AS
SELECT pu.id       AS purchaser_id,
       pu.name     AS name,
       pu.phone_no AS phone_no
FROM purchaser pu
WHERE pu.user_id = chatbot_uid();

CREATE VIEW v_suppliers AS
SELECT sp.id           AS supplier_id,
       sp.name         AS name,
       sp.gstin        AS gstin,
       sp.state        AS state,
       sp.phone_number AS phone_number
FROM supplier sp
WHERE sp.user_id = chatbot_uid();

CREATE VIEW v_purchases AS
SELECT t.purchase_id, t.invoice_no, t.invoice_date, t.supplier_name,
       t.taxable_amount, t.gst_amount, t.transport_charges, t.total_amount,
       t.paid_amount,
       ROUND(t.total_amount - t.paid_amount, 2) AS outstanding,
       CASE WHEN t.paid_amount <= 0 THEN 'UNPAID'
            WHEN t.total_amount - t.paid_amount < 0.005 THEN 'PAID'
            ELSE 'PARTIAL' END AS payment_status
FROM (SELECT pu.id                  AS purchase_id,
             pu.supplier_invoice_no AS invoice_no,
             pu.invoice_date        AS invoice_date,
             pu.supplier_name       AS supplier_name,
             pu.taxable_amount      AS taxable_amount,
             pu.cgst_amount + pu.sgst_amount + pu.igst_amount AS gst_amount,
             pu.transport_charges   AS transport_charges,
             pu.total_amount        AS total_amount,
             (SELECT COALESCE(SUM(pp.amount), 0) FROM purchase_payment pp WHERE pp.purchase_id = pu.id) AS paid_amount
      FROM purchase pu
      WHERE pu.user_id = chatbot_uid()
        AND pu.reverted = 0) t;

CREATE VIEW v_purchase_items AS
SELECT pi.purchase_id           AS purchase_id,
       pu.invoice_date          AS invoice_date,
       pu.supplier_name         AS supplier_name,
       pi.snapshot_product_name AS product_name,
       pi.snapshot_packing      AS packing,
       pi.batch_no              AS batch_no,
       pi.quantity              AS quantity,
       pi.free_quantity         AS free_quantity,
       pi.purchase_rate         AS purchase_rate,
       pi.discount_percent      AS discount_percent,
       pi.amount                AS amount,
       ROUND(pi.amount / (pi.quantity + pi.free_quantity), 4) AS unit_cost,
       pi.expiry_date           AS expiry_date
FROM purchase_items pi
         JOIN purchase pu ON pu.id = pi.purchase_id
WHERE pu.user_id = chatbot_uid()
  AND pu.reverted = 0;