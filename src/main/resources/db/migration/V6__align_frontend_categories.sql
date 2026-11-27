INSERT INTO category (id, name, created_at)
SELECT 'INCOME', '급여 / 부수입', created_at FROM category WHERE id = 'SALARY';

UPDATE ledger SET category_id = 'INCOME' WHERE category_id = 'SALARY';
UPDATE forecast_result SET category_id = 'INCOME' WHERE category_id = 'SALARY';
DELETE FROM category WHERE id = 'SALARY';

UPDATE category SET name = '식비 / 카페' WHERE id = 'FOOD';
UPDATE category SET name = '주거 / 통신' WHERE id = 'HOUSING';
UPDATE category SET name = '쇼핑 / 패션' WHERE id = 'SHOPPING';
UPDATE category SET name = '교통 / 차량' WHERE id = 'TRANSPORT';
UPDATE category SET name = '문화 / 여가' WHERE id = 'LEISURE';
UPDATE category SET name = '의료' WHERE id = 'HEALTH';
