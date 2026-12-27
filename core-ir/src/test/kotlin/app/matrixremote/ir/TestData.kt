package app.matrixremote.ir

import java.io.File

object TestData {
    private val dir = File(System.getProperty("assets.dir"))
    val matrixText = File(dir, "matrix_ir_codes.json").readText()
    val matrix = MatrixFile.parse(matrixText)
    val satellite = SatelliteFile.parse(File(dir, "satellite_db.json").readText())
    val db = CodeDatabase(matrix, satellite)
    val plan = ScanPlan.build(db)
}

fun nec(hex: Long) = IrCode.Nec(hex.toInt())
