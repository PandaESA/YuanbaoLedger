param(
    [Parameter(Mandatory)][string]$InputCsv,
    [Parameter(Mandatory)][string]$OutputCsv
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$source = (Resolve-Path -LiteralPath $InputCsv).Path
$destination = [IO.Path]::GetFullPath($OutputCsv)
if ($source -eq $destination -or (Test-Path -LiteralPath $destination)) {
    throw 'Use a new output path for the Excel round trip'
}

$excel = New-Object -ComObject Excel.Application
$sessionOwned = $false
$workbook = $null
try {
    $books = $excel.Workbooks
    if ($books.Count -ne 0) { throw 'Excel did not return an isolated empty session' }
    $sessionOwned = $true
    $excel.Visible = $false
    $excel.DisplayAlerts = $false
    $excel.EnableEvents = $false

    # General columns show what Excel automatically converts. Close without saving.
    $books.OpenText($source, 65001, 1, 1, 1, $false, $false, $false, $true)
    $workbook = $excel.ActiveWorkbook
    $date = $workbook.Worksheets.Item(1).Range('A2').Value2
    $amount = $workbook.Worksheets.Item(1).Range('D2').Value2
    $general = [ordered]@{date = $date; amount = $amount}
    $workbook.Close($false)
    $workbook = $null

    # Use the Excel Text/CSV Power Query engine with no automatic date or number conversion.
    $workbook = $books.Add()
    $formula = 'let Source = Csv.Document(File.Contents("' + $source.Replace('"', '""') +
        '"), [Delimiter=",", Columns=5, Encoding=65001, QuoteStyle=QuoteStyle.Csv]), ' +
        'Headers = Table.PromoteHeaders(Source), ' +
        'Typed = Table.TransformColumnTypes(Headers, List.Transform(Table.ColumnNames(Headers), each {_, type text})) in Typed'
    [void]$workbook.Queries.Add('LedgerCsv', $formula)
    $sheet = $workbook.Worksheets.Item(1)
    $connection = 'OLEDB;Provider=Microsoft.Mashup.OleDb.1;Data Source=$Workbook$;Location=LedgerCsv;Extended Properties=""'
    $table = $sheet.ListObjects.Add(3, $connection, [Type]::Missing, 1, $sheet.Range('A1'))
    $query = $table.QueryTable
    $query.CommandType = 2
    $query.CommandText = 'SELECT * FROM [LedgerCsv]'
    if (-not $query.Refresh($false)) { throw 'Excel did not load the native CSV query' }
    $range = $table.Range
    if ($range.Columns.Count -ne 5) { throw 'Expected the original five CSV columns in Excel' }
    $values = $range.Value2
    $rows = [System.Collections.Generic.List[object]]::new()
    for ($row = 1; $row -le $range.Rows.Count; $row++) {
        $rows.Add(@(for ($column = 1; $column -le 5; $column++) { $values[$row, $column] }))
    }
    $workbook.SaveAs($destination, 62)  # xlCSVUTF8
    if (-not (Test-Path -LiteralPath $destination -PathType Leaf)) { throw 'Excel did not write the output CSV' }
    [pscustomobject]@{
        engine = 'Microsoft Excel'
        importEngine = 'Excel Power Query CSV'
        version = [string]$excel.Version
        build = [string]$excel.Build
        generalFirstDateAndAmount = $general
        cells = $rows.ToArray()
    } | ConvertTo-Json -Depth 6 -Compress
} finally {
    if ($null -ne $workbook) { $workbook.Close($false) }
    if ($sessionOwned) { $excel.Quit() }
    [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($excel)
}
