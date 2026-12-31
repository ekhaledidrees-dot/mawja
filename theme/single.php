<?php
/** المقال، بالعربية أو الإنجليزية. */
get_header();
the_post();
$m                  = mawja_meta();
list( $html, $toc ) = mawja_toc( apply_filters( 'the_content', get_the_content() ) );
$pic                = mawja_cover( mawja_lang() . '-post-' . get_post_field( 'post_name' ), '', true );
$day                = get_the_modified_date( 'Y-m-d' );
?>
<article class="<?php echo $pic ? 'has-cover' : 'plain'; ?> post">
	<header class="wrap head"><div>
		<?php echo mawja_crumbs(); ?>
		<h1><?php echo str_replace( 'Wi-Fi', '<span class="nb">Wi-Fi</span>', esc_html( get_the_title() ) ); ?></h1>
		<p class="meta"><img src="<?php echo esc_url( mawja_asset( 'owner.webp' ) ); ?>" width="360" height="357" alt=""><span><a href="<?php echo esc_url( mawja_url( 'about' ) ); ?>"><?php echo mawja_t( 'خالد ادريس', 'Khaled Idrees' ); ?></a><br><?php echo mawja_t( 'آخر تحديث', 'Updated' ); ?> <time datetime="<?php echo esc_attr( $day ); ?>"><?php echo esc_html( mawja_date( $day ) ); ?></time></span></p>
	</div><?php echo $pic; ?></header>
	<div class="wrap body">
		<?php echo mawja_toc_html( $toc, ! empty( $m['faq'] ) ); ?>
		<div class="prose">
		<?php echo $html; ?>
		<?php echo mawja_faq( $m ); ?>
		<?php echo mawja_support_strip(); ?>
		<?php echo mawja_after( $m ); ?>
		</div>
	</div>
	<div class="wrap end"><?php echo mawja_endbar(); ?></div>
</article>
<?php
get_footer();
