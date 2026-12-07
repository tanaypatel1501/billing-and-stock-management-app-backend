-- Add transport/courier/freight charges column to purchase table
ALTER TABLE purchase
ADD COLUMN transport_charges DECIMAL(15,2) NOT NULL DEFAULT 0.00 AFTER igst_amount;
