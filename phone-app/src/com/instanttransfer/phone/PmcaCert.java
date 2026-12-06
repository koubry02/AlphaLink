package com.instanttransfer.phone;

/**
 * The key and certificates the camera's app installer accepts for its "app store" connection when
 * a computer (here, the phone) stands in for Sony's store. It's the public *.localtest.me wildcard
 * key that Sony-PMCA-RE (by ma1co, MIT licence) ships for the same purpose; it guards nothing.
 */
final class PmcaCert {
    private PmcaCert() {}

    /** PKCS#8 RSA private key, base64. */
    static final String KEY =
            "MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC+JtxsEoIkYKkOQm2z+ImmpInKxB2kobM1ou03hsdTp03j"
            + "cHVTiXK7yRTL49avOt3aPgZazCRqWU3YuhRRSCTIsjAdO+2DYmmJ9mOtUQtICf+PZ7bEZp3v9pOSNjEzakKmjVFBvtOHd+nY"
            + "vqMplXb7FCrzAXoKbc3q5DfBXg0xZLrOO5A9GDr9e/k/topyW+4QdZbOyCwqmCNKCqtchBdUdk3WZuJfZiJlQt60ujpEE6Lc"
            + "M3VmqFh78wUvhwgUpta6tE9TuVzzMcoyJQImZLhQYV6vjnzidIo52M3i+W/uvXGRcK47A+XdfXCtp0DaD8ZKPWVxPxIq4yzG"
            + "O3mIQ3dfAgMBAAECggEAB2wA4n7+cWkMcDALlCC5TrXRYwawmYJuOkO3upkaIpu/IId9LNuKjOXWV/b2pDRKAIC3QsgBC92c"
            + "ej8ZF+sW9HZwBlQWezBWKjphvZwSMqehP/muWpAezgTz0Zsn5HfbTiDp8QT/wKPfjsQyHidlU3uACagfGVUb2nU57+Q545mX"
            + "nHySD+gbQqamnNjgmEVTUOMg0Io92gJUyJZSkyh81HcYsaa+URtKpU5ALxDYvXzyBveOTcmoYSmayZqQMLnNqnAM0RgWJqxt"
            + "6qQelT59BFP44d+ZUBOYqBnf9N9H18LQOAJ+uWPd7+OJHOhwmSMKKVsOZgFidJpRNyfvKAvjMQKBgQDI7cHbUOvTK6+C1XRz"
            + "RTEd2L99HdGUvbJru8Uimq9QdH1Usy8okY778P2e//Ry5MHpPxfzZLKPEmgD+hK3lwwuvoAaoeSY4//+y2/ZGGvpJTEGpD5g"
            + "I2k4SSJRcaBGnddOwjwsMqkyTmpiuC/IxBSGAJ7orguJprepHQuSt7F0QwKBgQDyRO+LPgVCHUQ60ZcDPv04E9bBdJxII2vx"
            + "TxyWBPo1ENFtJ0bw3LDx9BSpdQUMMVCSl4t33YkVyjhYWyYS6eOskIxZaK8DCFTDSa5uxc7zULghBEJiCGkeuwSKlEB4eUPP"
            + "qYEYKVIpebXhrg48e0v7/qOED+IGA/4Y1IGIvkBstQKBgH4pO3W347seTP+7g3j1UxfIhsPKu1PHoIYgynEl6zp7Sk6qi8vP"
            + "SZZMBROW5yhVFqSb5y/+ZFeNWR5WIPaBszaOiuUuDdkqIA0eM8Z+nRMxNQ1Uh43Z7jFXSmMVE2wDo7NiJmIiFTbvIcGGoQpQ"
            + "hAp3zU+QKNJvihZ3lFK1YIj9AoGBAI3LJPw093TjlixqwNzIgAHTMq0VJ+bcvG+GYu+2yA5I4pnlFBMix3lE5tbrQ2IIduTl"
            + "R16HTZVwPpwP9O+67mLwUwR9TXkT5jBKLopswZwM0UeZq5Se4Y9328eTz0vzhWnEBmdyv8DAmGAWtARYEXfSaDeB6EKnEY/M"
            + "yGeVGjXFAoGAHAKR9vvCo6sTjRwCutyTBowgyRGZu3ddnVS7YhdQcmiB0iRLYS+l+mt12HDGdJzqOKFlBexkuuAjfQX+LuVb"
            + "xFFNlBUTLE28DfsnuqW7hmUJqnHttDXZyraodyF4M0NgPLfq3uOpKDi9gbtcDQY909V3yW42yoOanE+2PAJsfq0=";

    /** The certificate, then its issuer, DER in base64. */
    static final String[] CHAIN = {
            "MIIFEDCCA/igAwIBAgIRALdZa5azVLbb1FosG+jnHWIwDQYJKoZIhvcNAQEFBQAwcjELMAkGA1UEBhMCR0IxGzAZBgNVBAgT"
            + "EkdyZWF0ZXIgTWFuY2hlc3RlcjEQMA4GA1UEBxMHU2FsZm9yZDEaMBgGA1UEChMRQ09NT0RPIENBIExpbWl0ZWQxGDAWBgNV"
            + "BAMTD0Vzc2VudGlhbFNTTCBDQTAeFw0xMjA1MTcwMDAwMDBaFw0xMzA1MTcyMzU5NTlaMFwxITAfBgNVBAsTGERvbWFpbiBD"
            + "b250cm9sIFZhbGlkYXRlZDEeMBwGA1UECxMVRXNzZW50aWFsU1NMIFdpbGRjYXJkMRcwFQYDVQQDFA4qLmxvY2FsdGVzdC5t"
            + "ZTCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAL4m3GwSgiRgqQ5CbbP4iaakicrEHaShszWi7TeGx1OnTeNwdVOJ"
            + "crvJFMvj1q863do+BlrMJGpZTdi6FFFIJMiyMB077YNiaYn2Y61RC0gJ/49ntsRmne/2k5I2MTNqQqaNUUG+04d36di+oymV"
            + "dvsUKvMBegptzerkN8FeDTFkus47kD0YOv17+T+2inJb7hB1ls7ILCqYI0oKq1yEF1R2TdZm4l9mImVC3rS6OkQTotwzdWao"
            + "WHvzBS+HCBSm1rq0T1O5XPMxyjIlAiZkuFBhXq+OfOJ0ijnYzeL5b+69cZFwrjsD5d19cK2nQNoPxko9ZXE/EirjLMY7eYhD"
            + "d18CAwEAAaOCAbUwggGxMB8GA1UdIwQYMBaAFNrL6q1bCF3M//wmVM5J5VXGOPT4MB0GA1UdDgQWBBRs5gYy3q9qoUierx3P"
            + "wgRwJCBh5DAOBgNVHQ8BAf8EBAMCBaAwDAYDVR0TAQH/BAIwADA0BgNVHSUELTArBggrBgEFBQcDAQYIKwYBBQUHAwIGCisG"
            + "AQQBgjcKAwMGCWCGSAGG+EIEATBFBgNVHSAEPjA8MDoGCysGAQQBsjEBAgIHMCswKQYIKwYBBQUHAgEWHWh0dHBzOi8vc2Vj"
            + "dXJlLmNvbW9kby5jb20vQ1BTMDsGA1UdHwQ0MDIwMKAuoCyGKmh0dHA6Ly9jcmwuY29tb2RvY2EuY29tL0Vzc2VudGlhbFNT"
            + "TENBLmNybDBuBggrBgEFBQcBAQRiMGAwOAYIKwYBBQUHMAKGLGh0dHA6Ly9jcnQuY29tb2RvY2EuY29tL0Vzc2VudGlhbFNT"
            + "TENBXzIuY3J0MCQGCCsGAQUFBzABhhhodHRwOi8vb2NzcC5jb21vZG9jYS5jb20wJwYDVR0RBCAwHoIOKi5sb2NhbHRlc3Qu"
            + "bWWCDGxvY2FsdGVzdC5tZTANBgkqhkiG9w0BAQUFAAOCAQEATxMTIV65LNbcSp+pJnddpbQbiJixh1OF1Xw6Q7seAAgjKHz9"
            + "fYSVsLsgqAJNgAT6WYM9TB+v/PCVmEHowsh8LntSX1w7RbzAhyQhsFCMejIfHhXiOKfCJ5dQHd94RH3M/pPaueokRNd/fxtU"
            + "caor9Zd8Evird0g8ZbJRkXXDrrQQibvSG3gJgPNPYU//0S/5wprq751ufXYHGH1nZ62dVjG/k6Ul3At5HyWduHO927NRY/GY"
            + "HxXIgzWbVQQ4upSOO1wp0n6Ro3zFsQZC+0ZTzicWGpC7CixUwXp7ph2B9g/+Xlc2iu71E+s1yJTRObHzW7oyivIws1D5XZZd"
            + "yN6haQ==",
            "MIIFAzCCA+ugAwIBAgIQGLLLuqME8aAPwfLzJkYqSjANBgkqhkiG9w0BAQUFADCBgTELMAkGA1UEBhMCR0IxGzAZBgNVBAgT"
            + "EkdyZWF0ZXIgTWFuY2hlc3RlcjEQMA4GA1UEBxMHU2FsZm9yZDEaMBgGA1UEChMRQ09NT0RPIENBIExpbWl0ZWQxJzAlBgNV"
            + "BAMTHkNPTU9ETyBDZXJ0aWZpY2F0aW9uIEF1dGhvcml0eTAeFw0wNjEyMDEwMDAwMDBaFw0xOTEyMzEyMzU5NTlaMHIxCzAJ"
            + "BgNVBAYTAkdCMRswGQYDVQQIExJHcmVhdGVyIE1hbmNoZXN0ZXIxEDAOBgNVBAcTB1NhbGZvcmQxGjAYBgNVBAoTEUNPTU9E"
            + "TyBDQSBMaW1pdGVkMRgwFgYDVQQDEw9Fc3NlbnRpYWxTU0wgQ0EwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQCt"
            + "8AiwcsargxIxF3CJhakgEtSYau2A1NHf5I5ZLdOWIY120j8YC0YZYwvHIPPlC92AGvFaoL0dds23Izp0XmEbdaqb1IX04XiR"
            + "0y3hr/yYLgbSeT1awB8hLRyuIVPGOqchfr7tZ291HRqfalsGs2rjsQuqag7nbWzDypWMN84hHzWQfdvaGlyoiBSyD8gSIF/F"
            + "03/o4Tjg27z5H6Gq1huQByH6RSRQXScqoChBRVt9vKCiL6qbfltTxfEFFld+Edc7tNkBdtzffRDPUanlOPJ7FAB1WfnwWdsX"
            + "Pvev5gItpHnBXaIcw5rIp6gLSApqLn8tl2X2xQScRMiZln5+pN0vAgMBAAGjggGDMIIBfzAfBgNVHSMEGDAWgBQLWOWLxkwV"
            + "N6RAqTCpIb5HNlpW/zAdBgNVHQ4EFgQU2svqrVsIXcz//CZUzknlVcY49PgwDgYDVR0PAQH/BAQDAgEGMBIGA1UdEwEB/wQI"
            + "MAYBAf8CAQAwIAYDVR0lBBkwFwYKKwYBBAGCNwoDAwYJYIZIAYb4QgQBMD4GA1UdIAQ3MDUwMwYEVR0gADArMCkGCCsGAQUF"
            + "BwIBFh1odHRwczovL3NlY3VyZS5jb21vZG8uY29tL0NQUzBJBgNVHR8EQjBAMD6gPKA6hjhodHRwOi8vY3JsLmNvbW9kb2Nh"
            + "LmNvbS9DT01PRE9DZXJ0aWZpY2F0aW9uQXV0aG9yaXR5LmNybDBsBggrBgEFBQcBAQRgMF4wNgYIKwYBBQUHMAKGKmh0dHA6"
            + "Ly9jcnQuY29tb2RvY2EuY29tL0NvbW9kb1VUTlNHQ0NBLmNydDAkBggrBgEFBQcwAYYYaHR0cDovL29jc3AuY29tb2RvY2Eu"
            + "Y29tMA0GCSqGSIb3DQEBBQUAA4IBAQAtlzR6QDLqcJcvgTtLeRJ3rvuq1xqo2l/zodueTZbLN3qo6u6bldudu+Ennv1F7Q5S"
            + "lqz0J790qpL0pcRDAB8OtXj5isWMcL2aejGjKdBZa0wztSz4iw+SY1dWrCRnilsvKcKxudokxeRiDn55w/65g+onO7wdQ7Vu"
            + "F6r7yJiIatnyfKH2cboZT7g440LX8NqxwCPf3dfxp+0Jj1agq8MLy6SSgIGSH6lv+Wwz3D5XxqfyH8wqfOQsTEZf6/Nh9yvE"
            + "NZ+NWPU6g0QO2JOsTGvMd/QDzczc4BxLXSXaPV7Od4rhPsbXlM1wSTz/Dr0ISKvlUhQVnQ6cGodWaK2cCQBk",
    };
}
