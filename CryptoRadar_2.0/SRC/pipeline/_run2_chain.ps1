
$root = 'D:\crypto\CryptoRadar_2.0'
$log = Join-Path $root 'EXPERIMENTS\logs\14_run2_chain.log'
"[$(Get-Date -Format o)] run2 chain start" | Out-File $log -Encoding utf8
python (Join-Path $root 'SRC\pipeline\run_models.py') *>> $log
"[$(Get-Date -Format o)] models done" | Out-File $log -Append -Encoding utf8
python (Join-Path $root 'SRC\pipeline\run_selection.py') *>> $log
"[$(Get-Date -Format o)] selection done" | Out-File $log -Append -Encoding utf8
python (Join-Path $root 'SRC\pipeline\run_post_p0_validation.py') *>> $log
"[$(Get-Date -Format o)] validation done" | Out-File $log -Append -Encoding utf8
Get-Content $log -Tail 25
