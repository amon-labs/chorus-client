use std::path::Path;

use sqlx::{
    SqlitePool,
    migrate::Migrator,
    sqlite::{SqliteConnectOptions, SqlitePoolOptions},
};

async fn open(path: &Path) -> Result<SqlitePool, sqlx::Error> {
    SqlitePoolOptions::new()
        .max_connections(1)
        .connect_with(
            SqliteConnectOptions::new()
                .filename(path)
                .create_if_missing(true),
        )
        .await
}

#[tokio::test]
async fn bundled_storage_migrates_and_isolates_account_files()
-> Result<(), Box<dyn std::error::Error>> {
    let scratch = tempfile::tempdir()?;
    let migrations =
        Migrator::new(Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/migrations"))
            .await?;
    let a_path = scratch.path().join("synthetic-a.sqlite");
    let b_path = scratch.path().join("synthetic-b.sqlite");
    let a = open(&a_path).await?;
    migrations.run(&a).await?;
    sqlx::query("INSERT INTO fixture VALUES (?)")
        .bind("chorus")
        .execute(&a)
        .await?;
    sqlx::query("INSERT INTO fixture_search VALUES (?)")
        .bind("chorus")
        .execute(&a)
        .await?;
    let found: String = sqlx::query_scalar(
        "SELECT content FROM fixture_search WHERE fixture_search MATCH 'chorus'",
    )
    .fetch_one(&a)
    .await?;
    assert_eq!(found, "chorus");

    a.close().await;
    assert!(matches!(
        sqlx::query("SELECT 1").execute(&a).await,
        Err(sqlx::Error::PoolClosed)
    ));

    let reopened = open(&a_path).await?;
    migrations.run(&reopened).await?;
    let count: i64 = sqlx::query_scalar("SELECT count(*) FROM fixture")
        .fetch_one(&reopened)
        .await?;
    assert_eq!(count, 1);

    let b = open(&b_path).await?;
    migrations.run(&b).await?;
    let count: i64 = sqlx::query_scalar("SELECT count(*) FROM fixture")
        .fetch_one(&b)
        .await?;
    assert_eq!(count, 0);
    reopened.close().await;
    b.close().await;
    Ok(())
}
