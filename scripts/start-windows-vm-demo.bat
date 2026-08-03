@echo off

setlocal

cd /d "%~dp0.."



where python >nul 2>nul

if errorlevel 1 (

  echo [SafeOps] Python was not found in PATH.

  pause

  exit /b 1

)



where ssh >nul 2>nul

if errorlevel 1 (

  echo [SafeOps] OpenSSH was not found in PATH.

  pause

  exit /b 1

)



if not exist "web\dist\index.html" (

  echo [SafeOps] Missing web\dist\index.html. Run npm build first.

  pause

  exit /b 1

)



echo [SafeOps] Checking the Kylin VM deployment...

ssh -p 2222 -o BatchMode=yes -o ConnectTimeout=20 override@127.0.0.1 "cd /home/override/qilingos-safeops-agent-judge; if curl -fsS --max-time 5 http://127.0.0.1:18088/actuator/health -o /dev/null && curl -fsS --max-time 5 http://127.0.0.1:15173/ -o /dev/null; then echo '[SafeOps] VM services are healthy.'; else ./scripts/vm-demo.sh restart; fi"

if errorlevel 1 (

  echo [SafeOps] Could not prepare the VM deployment.

  echo [SafeOps] Confirm that the qiling VM is running and SSH port 2222 is available.

  pause

  exit /b 1

)



curl.exe --fail --silent --max-time 10 http://127.0.0.1:15175/actuator/health >nul 2>nul

if not errorlevel 1 (

  echo [SafeOps] The Windows VM bridge is already running.

  start "" http://127.0.0.1:15175

  exit /b 0

)



echo [SafeOps] Starting Windows-to-VM bridge...

echo [SafeOps] Open http://127.0.0.1:15175

echo [SafeOps] Keep this window open during the demo.

start "" /b powershell -NoProfile -Command "Start-Sleep -Seconds 2; Start-Process 'http://127.0.0.1:15175'"

python "scripts\windows-vm-bridge.py" --directory "web\dist" --port 15175 --ssh-host "override@127.0.0.1" --ssh-port 2222 --backend-port 18088



if errorlevel 1 (

  echo [SafeOps] Bridge stopped with an error.

  pause

)
