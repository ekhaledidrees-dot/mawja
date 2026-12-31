</main>
<footer class="foot"><div class="wrap">
	<p class="foot-brand"><a class="brand" href="<?php echo esc_url( mawja_url( 'home' ) ); ?>"><img src="<?php echo esc_url( mawja_asset( 'icon.svg' ) ); ?>" width="32" height="32" alt="" loading="lazy"><?php echo mawja_t( 'موجة', 'Mawja' ); ?></a> <span><?php echo mawja_t( 'تحكم بشبكة هاتفك وبيتك', 'Your phone and home network' ); ?></span></p>
	<nav aria-label="<?php echo mawja_t( 'روابط الموقع', 'Site links' ); ?>"><ul class="foot-main">
		<?php foreach ( array( 'features', 'blog', 'compare', 'guide', 'faq', 'about', 'support', 'contact' ) as $s ) : ?>
		<li><a href="<?php echo esc_url( mawja_url( $s ) ); ?>"><?php echo esc_html( mawja_name( $s ) ); ?></a></li>
		<?php endforeach; ?>
	</ul></nav>
	<ul class="foot-small">
		<?php foreach ( array( 'privacy', 'terms', 'open-source', 'verify' ) as $s ) : ?>
		<li><a href="<?php echo esc_url( mawja_url( $s ) ); ?>"><?php echo esc_html( mawja_name( $s ) ); ?></a></li>
		<?php endforeach; ?>
		<li><a href="<?php echo esc_url( MAWJA_DALW . mawja_t( '', 'en/' ) ); ?>"><?php echo mawja_t( 'تطبيق دلو', 'Dalw app' ); ?></a></li>
	</ul>
	<p class="dedication"><?php echo mawja_t( 'هذا التطبيق زكاة علمي وعن روح والدتي جهيدة السوادي رحمها الله. اللهم اغفر لها وارحمها.', 'This app is the zakat of my knowledge and for the soul of my mother, Jahida Al-Sawadi, may God have mercy on her. O God, forgive her and have mercy on her.' ); ?></p>
	<p class="copyright">© <?php echo esc_html( gmdate( 'Y' ) ); ?> <?php echo mawja_t( 'خالد ادريس', 'Khaled Idrees' ); ?></p>
</div></footer>
<?php wp_footer(); ?>
</body>
</html>
