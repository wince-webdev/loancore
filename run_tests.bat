@echo off
cd C:\laragon\www\wince\JAVA\LoanCore
.\mvnw test -Dtest=LoanDisbursementApiTest,CircuitBreakerTest 2>&1 | find "Tests run:"
echo.
echo ================================
echo FINISHED
pause