val intent = Intent(this, ScannerService::class.java).apply {
    putExtra("RESULT_CODE", resultCode)
    putExtra("DATA", data)
}
