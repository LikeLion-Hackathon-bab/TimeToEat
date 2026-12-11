-- db/meal_extra.sql 되돌리기(#693). 앱을 이전 버전으로 돌린 뒤에만 실행한다.
-- 같이 먹은 메뉴 기록이 모두 지워진다. 이전 버전 앱은 이 표를 쓰지 않으니 남겨 둬도 된다.
-- 여러 번 실행해도 결과가 같다.

DROP TABLE IF EXISTS meal_extra;
