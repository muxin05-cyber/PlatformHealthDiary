# v200 smoke-test for /api/kb/* — prints ASCII status lines only.
# Russian payloads are written to files and inspected with the read tool.
#
# v209: контракт прав изменился. `rightsStatus` при загрузке больше не
# читается — документ всегда создаётся с `not_checked`. Подтверждать права
# может только аккаунт с ролью `admin` (POST /documents/{id}/rights), поэтому
# блок «права» ниже для демо-врача (роль clinician) вернёт 403 — это ожидаемо,
# а не регресс. Чтобы прогнать блок целиком, выдайте демо-аккаунту роль:
#   INSERT INTO users.account_roles(account_id, role_code)
#   VALUES ('<account_id>', 'admin') ON CONFLICT DO NOTHING;
$ErrorActionPreference = 'Stop'
$base = 'http://127.0.0.1:8080'
$fixtures = 'C:\Users\Паша\Documents\Programming HealthDiary\docs\design\v200-shots\fixtures'
$out = 'C:\Users\Паша\Documents\Programming HealthDiary\docs\design\v200-shots\smoke'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$curl = 'curl.exe'

$loginBody = Join-Path $out 'login-body.json'
[System.IO.File]::WriteAllText($loginBody, '{"email":"demo@healthdiary.ru","password":"Demo12345"}', [System.Text.UTF8Encoding]::new($false))
& $curl -s -X POST "$base/api/auth/login" -H 'Content-Type: application/json;charset=UTF-8' --data-binary "@$loginBody" -o (Join-Path $out 'login.json')
$token = (Get-Content (Join-Path $out 'login.json') -Raw -Encoding UTF8 | ConvertFrom-Json).token
if (-not $token) { throw 'login failed' }
$auth = "Authorization: Bearer $token"
"login: ok"

$surveySleep = '4cd307a5-d114-412d-b0b5-147fb6aea183'
$surveyMarvel = '472d9590-7596-4bcb-aa54-68bd8e71151d'

function Upload($file, $survey, $rights, $label) {
    $target = Join-Path $out "$label.json"
    $code = & $curl -s -o $target -w '%{http_code}' -X POST "$base/api/kb/documents" `
        -H $auth -F "file=@$file" -F "surveyId=$survey" -F "rightsStatus=$rights"
    "upload $label -> $code"
}

Upload (Join-Path $fixtures 'sleep-hygiene.docx') $surveySleep 'permitted' 'up-docx'
Upload (Join-Path $fixtures 'sleep-diary.md') $surveySleep 'not_checked' 'up-md'
Upload (Join-Path $fixtures 'who-sleep-scale.pdf') $surveyMarvel 'public_domain' 'up-pdf'
Upload (Join-Path $fixtures 'fatigue-methodology.txt') $surveySleep 'permitted' 'up-txt'

# отказы: недопустимый формат, скан без текста, битый PDF, дубликат
Upload (Join-Path $fixtures 'notes.rtf') $surveySleep 'permitted' 'bad-rtf'
Upload (Join-Path $fixtures 'scan-no-text.pdf') $surveySleep 'permitted' 'bad-scan'
Upload (Join-Path $fixtures 'broken.pdf') $surveySleep 'permitted' 'bad-broken'
Upload (Join-Path $fixtures 'sleep-hygiene.docx') $surveySleep 'permitted' 'bad-dup'

$code = & $curl -s -o (Join-Path $out 'list.json') -w '%{http_code}' "$base/api/kb/documents" -H $auth
"list all -> $code"
$code = & $curl -s -o (Join-Path $out 'list-sleep.json') -w '%{http_code}' "$base/api/kb/documents?surveyId=$surveySleep" -H $auth
"list survey -> $code"

$docxId = (Get-Content (Join-Path $out 'up-docx.json') -Raw -Encoding UTF8 | ConvertFrom-Json).id
$mdId = (Get-Content (Join-Path $out 'up-md.json') -Raw -Encoding UTF8 | ConvertFrom-Json).id
"docxId: $docxId"
"mdId:   $mdId"

$code = & $curl -s -o (Join-Path $out 'chunks-docx.json') -w '%{http_code}' "$base/api/kb/documents/$docxId/chunks" -H $auth
"chunks docx -> $code"
$code = & $curl -s -o (Join-Path $out 'file-docx.json') -w '%{http_code}' "$base/api/kb/documents/$docxId/file" -H $auth
"file docx -> $code"

# поиск: словоформа из методики (лексический, russian)
$query = [uri]::EscapeDataString('усталость')
$code = & $curl -s -o (Join-Path $out 'search.json') -w '%{http_code}' "$base/api/kb/search?q=$query" -H $auth
"search 'усталость' -> $code"
$query2 = [uri]::EscapeDataString('дневник сна')
$code = & $curl -s -o (Join-Path $out 'search2.json') -w '%{http_code}' "$base/api/kb/search?q=$query2" -H $auth
"search 'дневник сна' -> $code"

# права: md из not_checked в permitted, затем обратно
[System.IO.File]::WriteAllText((Join-Path $out 'rights.json'), '{"rightsStatus":"permitted"}', [System.Text.UTF8Encoding]::new($false))
$code = & $curl -s -o (Join-Path $out 'rights-ok.json') -w '%{http_code}' -X POST "$base/api/kb/documents/$mdId/rights" -H $auth -H 'Content-Type: application/json;charset=UTF-8' --data-binary "@$(Join-Path $out 'rights.json')"
"rights permitted -> $code"
[System.IO.File]::WriteAllText((Join-Path $out 'rights2.json'), '{"rightsStatus":"unknown_value"}', [System.Text.UTF8Encoding]::new($false))
$code = & $curl -s -o (Join-Path $out 'rights-bad.json') -w '%{http_code}' -X POST "$base/api/kb/documents/$mdId/rights" -H $auth -H 'Content-Type: application/json;charset=UTF-8' --data-binary "@$(Join-Path $out 'rights2.json')"
"rights bad value -> $code"

# чужой документ: без токена и с пустым токеном
$code = & $curl -s -o (Join-Path $out 'noauth.json') -w '%{http_code}' "$base/api/kb/documents"
"no token -> $code"

"--- done ---"
