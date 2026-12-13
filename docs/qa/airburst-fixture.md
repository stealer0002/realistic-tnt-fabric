# Airburst depth fixture missed the second layer

In src/gameTest/java/dev/realistictnt/port/SystemsTest.java:56, a center at +7.5
and a radius of 9 produce a geometric minimum of +3. The assertion expected +2.
Run runGameTest with high.above(7) to reproduce. Use high.above(6) to reach
+2 and check that the bottom dirt layer at +1 remains. This is a fixture issue.
